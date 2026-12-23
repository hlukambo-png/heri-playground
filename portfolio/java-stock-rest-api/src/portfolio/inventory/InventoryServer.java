package portfolio.inventory;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.Executors;

/** A small local REST API with no dependencies beyond Java's standard library. */
public final class InventoryServer implements AutoCloseable {
    private static final int MAX_BODY = 8192;
    private final HttpServer server;
    private final java.util.concurrent.ExecutorService executor;
    private final InventoryStore store;

    public InventoryServer(int port, Path file) throws IOException {
        store = new InventoryStore(file);
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", port), 0);
        executor = Executors.newFixedThreadPool(4);
        server.setExecutor(executor);
        server.createContext("/", this::handle);
    }

    public void start() { server.start(); }

    public int port() { return server.getAddress().getPort(); }

    @Override public void close() {
        server.stop(0);
        executor.shutdownNow();
    }

    public static void main(String[] args) throws IOException {
        int port = args.length > 0 ? Integer.parseInt(args[0]) : 8080;
        Path file = args.length > 1 ? Path.of(args[1]) : Path.of("data/inventory.tsv");
        InventoryServer app = new InventoryServer(port, file);
        Runtime.getRuntime().addShutdownHook(new Thread(app::close));
        app.start();
        System.out.println("StockTrack API listening at http://127.0.0.1:" + app.port());
    }

    private void handle(HttpExchange x) throws IOException {
        try {
            route(x);
        } catch (InventoryStore.NotFound e) {
            error(x, 404, e.getMessage());
        } catch (InventoryStore.Conflict e) {
            error(x, 409, e.getMessage());
        } catch (ClientError e) {
            error(x, e.status, e.getMessage());
        } catch (IllegalArgumentException e) {
            error(x, 400, e.getMessage());
        } catch (IOException e) {
            System.err.println("Request failed: " + e.getClass().getSimpleName());
            error(x, 500, "Storage or transport failure");
        } finally {
            x.close();
        }
    }

    private void route(HttpExchange x) throws IOException {
        String path = x.getRequestURI().getPath();
        String method = x.getRequestMethod();

        if (path.equals("/health")) {
            if (!method.equals("GET")) { methodNotAllowed(x, "GET"); return; }
            send(x, 200, "{\"status\":\"ok\"}");
            return;
        }
        if (path.equals("/items")) {
            switch (method) {
                case "GET" -> {
                    Map<String,String> query = fields(x.getRequestURI().getRawQuery());
                    boolean lowOnly = false;
                    if (!query.isEmpty()) {
                        requireKeys(query, Set.of("lowStock"));
                        String value = query.get("lowStock");
                        if (!Set.of("true", "false").contains(value)) {
                            throw new IllegalArgumentException("lowStock must be true or false");
                        }
                        lowOnly = Boolean.parseBoolean(value);
                    }
                    String data = String.join(",", store.list(lowOnly).stream().map(InventoryServer::json).toList());
                    send(x, 200, "[" + data + "]");
                }
                case "POST" -> {
                    Map<String,String> body = body(x);
                    requireKeys(body, Set.of("sku", "name", "quantity", "reorderLevel"));
                    InventoryStore.Item created = store.create(body.get("sku"), body.get("name"),
                        number(body, "quantity"), number(body, "reorderLevel"));
                    x.getResponseHeaders().set("Location", "/items/" + created.sku());
                    send(x, 201, json(created));
                }
                default -> methodNotAllowed(x, "GET, POST");
            }
            return;
        }
        String[] segments = path.split("/", -1);
        if ((segments.length == 3 || segments.length == 4) && segments[1].equals("items")
            && !segments[2].isEmpty()) {
            String sku = segments[2];
            if (segments.length == 3) {
                switch (method) {
                    case "GET" -> send(x, 200, json(store.get(sku)));
                    case "DELETE" -> {
                        store.delete(sku);
                        x.sendResponseHeaders(204, -1);
                    }
                    default -> methodNotAllowed(x, "GET, DELETE");
                }
                return;
            }
            if (segments[3].equals("stock")) {
                if (!method.equals("PATCH")) { methodNotAllowed(x, "PATCH"); return; }
                Map<String,String> body = body(x);
                requireKeys(body, Set.of("delta"));
                send(x, 200, json(store.adjust(sku, number(body, "delta"))));
                return;
            }
        }
        error(x, 404, "Unknown endpoint");
    }

    private static Map<String,String> body(HttpExchange x) throws IOException {
        String contentType = x.getRequestHeaders().getFirst("Content-Type");
        if (contentType == null || !contentType.split(";", 2)[0].strip()
            .equalsIgnoreCase("application/x-www-form-urlencoded")) {
            throw new ClientError(415, "Use application/x-www-form-urlencoded");
        }
        byte[] bytes = x.getRequestBody().readNBytes(MAX_BODY + 1);
        if (bytes.length > MAX_BODY) throw new ClientError(413, "Request body is too large");
        return fields(new String(bytes, StandardCharsets.UTF_8));
    }

    private static Map<String,String> fields(String encoded) {
        Map<String,String> result = new HashMap<>();
        if (encoded == null || encoded.isEmpty()) return result;
        for (String entry : encoded.split("&", -1)) {
            String[] pair = entry.split("=", 2);
            if (pair.length != 2) throw new IllegalArgumentException("Expected key=value pairs");
            String key = URLDecoder.decode(pair[0], StandardCharsets.UTF_8);
            String value = URLDecoder.decode(pair[1], StandardCharsets.UTF_8);
            if (result.putIfAbsent(key, value) != null) throw new IllegalArgumentException("Duplicate field: " + key);
        }
        return result;
    }

    private static void requireKeys(Map<String,String> map, Set<String> expected) {
        if (!map.keySet().equals(expected)) {
            throw new IllegalArgumentException("Expected fields: " + String.join(", ", new TreeSet<>(expected)));
        }
    }

    private static int number(Map<String,String> map, String key) {
        try { return Integer.parseInt(map.get(key)); }
        catch (NumberFormatException e) { throw new IllegalArgumentException(key + " must be an integer"); }
    }

    private static String quote(String value) {
        StringBuilder quoted = new StringBuilder("\"");
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            switch (c) {
                case '"' -> quoted.append("\\\"");
                case '\\' -> quoted.append("\\\\");
                default -> {
                    if (c < 32) quoted.append(String.format("\\u%04x", (int)c));
                    else quoted.append(c);
                }
            }
        }
        return quoted.append('"').toString();
    }

    private static String json(InventoryStore.Item i) {
        return "{\"sku\":" + quote(i.sku()) + ",\"name\":" + quote(i.name())
            + ",\"quantity\":" + i.quantity() + ",\"reorderLevel\":" + i.reorderLevel()
            + ",\"lowStock\":" + i.lowStock() + "}";
    }

    private static final class ClientError extends RuntimeException {
        final int status;
        ClientError(int status, String message) { super(message); this.status = status; }
    }

    private static void methodNotAllowed(HttpExchange x, String allow) throws IOException {
        x.getResponseHeaders().set("Allow", allow);
        error(x, 405, "Method not allowed");
    }

    private static void error(HttpExchange x, int status, String message) throws IOException {
        send(x, status, "{\"error\":" + quote(message) + "}");
    }

    private static void send(HttpExchange x, int status, String json) throws IOException {
        byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
        x.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        x.sendResponseHeaders(status, bytes.length);
        x.getResponseBody().write(bytes);
    }
}
