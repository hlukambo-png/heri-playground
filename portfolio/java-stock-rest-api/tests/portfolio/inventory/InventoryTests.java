package portfolio.inventory;

import java.io.IOException;
import java.net.URI;
import java.net.http.*;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.util.Comparator;

public final class InventoryTests {
    private static int checks;

    public static void main(String[] args) throws Exception {
        Path temp = Files.createTempDirectory("stocktrack-test-");
        try {
            units(temp.resolve("unit.tsv"));
            api(temp.resolve("api.tsv"));
            System.out.println("PASS: " + checks + " assertions (unit + HTTP integration + persistence)");
        } finally {
            try (var files = Files.walk(temp)) {
                for (Path file : files.sorted(Comparator.reverseOrder()).toList()) Files.deleteIfExists(file);
            }
        }
    }

    private static void units(Path file) throws Exception {
        InventoryStore store = new InventoryStore(file);
        equal(0, store.list(false).size());
        var item = store.create(" bolt-1 ", "M10 bolts", 12, 10);
        equal("BOLT-1", item.sku());
        equal(false, item.lowStock());
        equal(item, store.get("bolt-1"));
        expect(InventoryStore.Conflict.class, () -> store.create("BOLT-1", "Duplicate", 1, 1));
        expect(IllegalArgumentException.class, () -> store.create("bad/sku", "Invalid", 1, 1));
        expect(IllegalArgumentException.class, () -> store.create("X", " ", 1, 1));
        expect(IllegalArgumentException.class, () -> store.create("X", "Tab\tname", 1, 1));
        expect(IllegalArgumentException.class, () -> store.create("X", "Valid", -1, 1));
        expect(IllegalArgumentException.class, () -> store.create("X", "Valid", 1, -1));
        equal(10, store.adjust("bolt-1", -2).quantity());
        equal(true, store.get("bolt-1").lowStock());
        equal(1, store.list(true).size());
        expect(InventoryStore.Conflict.class, () -> store.adjust("bolt-1", -11));
        expect(IllegalArgumentException.class, () -> store.adjust("bolt-1", 0));
        equal(10, store.get("bolt-1").quantity());
        store.create("A", "Pack of \"washers\"", 1, 0);
        equal("A", store.list(false).getFirst().sku());
        InventoryStore reopened = new InventoryStore(file);
        equal(store.list(false), reopened.list(false));
        reopened.delete("A");
        expect(InventoryStore.NotFound.class, () -> reopened.get("A"));
        equal(1, new InventoryStore(file).list(false).size());
        Path invalid = file.resolveSibling("invalid.tsv");
        Files.writeString(invalid, "not valid");
        expect(IOException.class, () -> new InventoryStore(invalid));
        InventoryStore unsavable = new InventoryStore(invalid.resolve("child.tsv"));
        expect(IOException.class, () -> unsavable.create("X", "Valid", 1, 1));
        equal(0, unsavable.list(false).size());
    }

    private static void api(Path file) throws Exception {
        try (InventoryServer server = new InventoryServer(0, file)) {
            server.start();
            String base = "http://127.0.0.1:" + server.port();
            var client = HttpClient.newHttpClient();
            equal(200, request(client, base, "GET", "/health", null).statusCode());
            equal("[]", request(client, base, "GET", "/items", null).body());
            var response = request(client, base, "POST", "/items", "sku=nut-1&name=Steel+nut&quantity=10&reorderLevel=5");
            equal(201, response.statusCode());
            equal("/items/NUT-1", response.headers().firstValue("Location").orElseThrow());
            contains(response.body(), "\"quantity\":10");
            contains(response.body(), "\"lowStock\":false");
            contains(response.headers().firstValue("Content-Type").orElseThrow(), "application/json");
            equal(409, request(client, base, "POST", "/items", "sku=NUT-1&name=Other&quantity=0&reorderLevel=0").statusCode());
            equal(400, request(client, base, "POST", "/items", "sku=NUT-2&name=Other&quantity=abc&reorderLevel=0").statusCode());
            equal(400, request(client, base, "POST", "/items", "sku=NUT-2&name=Other&quantity=1").statusCode());
            equal(400, request(client, base, "POST", "/items", "sku=NUT-2&sku=NUT-3&name=Other&quantity=1&reorderLevel=0").statusCode());
            equal(415, client.send(HttpRequest.newBuilder(URI.create(base + "/items"))
                .POST(HttpRequest.BodyPublishers.ofString("{}")).header("Content-Type", "application/json").build(),
                HttpResponse.BodyHandlers.ofString()).statusCode());
            equal(413, request(client, base, "POST", "/items", "name=" + "x".repeat(9000)).statusCode());
            equal("[]", request(client, base, "GET", "/items?lowStock=true", null).body());
            equal(400, request(client, base, "GET", "/items?lowStock=maybe", null).statusCode());
            var adjustment = request(client, base, "PATCH", "/items/nut-1/stock", "delta=-5");
            equal(200, adjustment.statusCode());
            contains(adjustment.body(), "\"quantity\":5");
            contains(adjustment.body(), "\"lowStock\":true");
            contains(request(client, base, "GET", "/items?lowStock=true", null).body(), "\"sku\":\"NUT-1\"");
            equal(409, request(client, base, "PATCH", "/items/nut-1/stock", "delta=-6").statusCode());
            contains(request(client, base, "GET", "/items/nut-1", null).body(), "\"quantity\":5");
            equal(404, request(client, base, "GET", "/items/missing", null).statusCode());
            var wrong = request(client, base, "PUT", "/items/nut-1", null);
            equal(405, wrong.statusCode());
            equal("GET, DELETE", wrong.headers().firstValue("Allow").orElseThrow());
            equal(404, request(client, base, "GET", "/missing", null).statusCode());
        }
        try (InventoryServer reopened = new InventoryServer(0, file)) {
            reopened.start();
            String base = "http://127.0.0.1:" + reopened.port();
            var client = HttpClient.newHttpClient();
            contains(request(client, base, "GET", "/items/NUT-1", null).body(), "\"quantity\":5");
            equal(204, request(client, base, "DELETE", "/items/NUT-1", null).statusCode());
            equal(404, request(client, base, "GET", "/items/NUT-1", null).statusCode());
            equal("[]", request(client, base, "GET", "/items", null).body());
        }
    }

    private static HttpResponse<String> request(HttpClient c, String base, String method, String path, String form) throws Exception {
        var request = HttpRequest.newBuilder(URI.create(base + path)).timeout(java.time.Duration.ofSeconds(5));
        if (form != null) request.header("Content-Type", "application/x-www-form-urlencoded");
        request.method(method, form == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(form));
        return c.send(request.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
    }

    private static void equal(Object expected, Object actual) {
        checks++;
        if (!java.util.Objects.equals(expected, actual)) throw new AssertionError("Expected " + expected + ", got " + actual);
    }

    private static void contains(String actual, String expected) {
        checks++;
        if (!actual.contains(expected)) throw new AssertionError("Missing " + expected + " in " + actual);
    }

    private interface Throwing { void run() throws Exception; }

    private static void expect(Class<? extends Throwable> type, Throwing test) throws Exception {
        checks++;
        try { test.run(); }
        catch (Throwable actual) {
            if (type.isInstance(actual)) return;
            throw new AssertionError("Expected " + type.getSimpleName() + ", got " + actual, actual);
        }
        throw new AssertionError("Expected " + type.getSimpleName());
    }
}
