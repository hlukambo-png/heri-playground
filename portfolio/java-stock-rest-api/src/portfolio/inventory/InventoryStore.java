package portfolio.inventory;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

/** Validation, inventory operations and durable storage, independent of HTTP. */
public final class InventoryStore {
    public static final int MAX_QUANTITY = 1_000_000;

    public record Item(String sku, String name, int quantity, int reorderLevel) {
        public boolean lowStock() { return quantity <= reorderLevel; }
    }

    public static final class NotFound extends RuntimeException {
        public NotFound(String message) { super(message); }
    }

    public static final class Conflict extends RuntimeException {
        public Conflict(String message) { super(message); }
    }

    private final Path file;
    private TreeMap<String, Item> items = new TreeMap<>();

    public InventoryStore(Path file) throws IOException {
        this.file = file.toAbsolutePath();
        if (!Files.exists(this.file)) return;
        List<String> lines = Files.readAllLines(this.file, StandardCharsets.UTF_8);
        for (int i = 0; i < lines.size(); i++) {
            String[] f = lines.get(i).split("\\t", -1);
            try {
                if (f.length != 4) throw new IllegalArgumentException("Expected four fields");
                Item item = validatedItem(f[0], f[1], Integer.parseInt(f[2]), Integer.parseInt(f[3]));
                if (items.putIfAbsent(item.sku(), item) != null) {
                    throw new IllegalArgumentException("Duplicate SKU");
                }
            } catch (IllegalArgumentException e) {
                throw new IOException("Invalid inventory data at line " + (i + 1), e);
            }
        }
    }

    public synchronized List<Item> list(boolean lowOnly) {
        return items.values().stream().filter(i -> !lowOnly || i.lowStock()).toList();
    }

    public synchronized Item get(String sku) {
        String key = normalizedSku(sku);
        Item item = items.get(key);
        if (item == null) throw new NotFound("Item not found");
        return item;
    }

    public synchronized Item create(String sku, String name, int quantity, int reorderLevel) throws IOException {
        Item item = validatedItem(sku, name, quantity, reorderLevel);
        if (items.containsKey(item.sku())) throw new Conflict("SKU already exists");
        TreeMap<String, Item> next = new TreeMap<>(items);
        next.put(item.sku(), item);
        save(next);
        return item;
    }

    public synchronized Item adjust(String sku, int delta) throws IOException {
        Item old = get(sku);
        if (delta == 0 || delta > MAX_QUANTITY || delta < -MAX_QUANTITY) {
            throw new IllegalArgumentException("delta must be nonzero and within ±1000000");
        }
        long quantity = (long)old.quantity() + delta;
        if (quantity < 0 || quantity > MAX_QUANTITY) {
            throw new Conflict("Adjustment would exceed allowed stock range");
        }
        Item updated = new Item(old.sku(), old.name(), (int)quantity, old.reorderLevel());
        TreeMap<String, Item> next = new TreeMap<>(items);
        next.put(updated.sku(), updated);
        save(next);
        return updated;
    }

    public synchronized void delete(String sku) throws IOException {
        Item old = get(sku);
        TreeMap<String, Item> next = new TreeMap<>(items);
        next.remove(old.sku());
        save(next);
    }

    private static String normalizedSku(String sku) {
        if (sku == null) throw new IllegalArgumentException("sku is required");
        String key = sku.strip().toUpperCase(Locale.ROOT);
        if (!key.matches("[A-Z0-9][A-Z0-9-]{0,29}")) {
            throw new IllegalArgumentException("sku must contain 1–30 letters, digits or hyphens and begin with a letter or digit");
        }
        return key;
    }

    private static Item validatedItem(String sku, String name, int quantity, int reorderLevel) {
        String key = normalizedSku(sku);
        if (name == null || name.isBlank() || name.length() > 100 ||
            name.codePoints().anyMatch(Character::isISOControl)) {
            throw new IllegalArgumentException("name must contain 1–100 non-control characters");
        }
        if (quantity < 0 || quantity > MAX_QUANTITY || reorderLevel < 0 || reorderLevel > MAX_QUANTITY) {
            throw new IllegalArgumentException("quantity and reorderLevel must be between 0 and 1000000");
        }
        return new Item(key, name.strip(), quantity, reorderLevel);
    }

    /** Write the next snapshot before replacing the in-memory state. */
    private void save(TreeMap<String, Item> next) throws IOException {
        Path parent = file.getParent();
        Files.createDirectories(parent);
        Path temp = Files.createTempFile(parent, "stock-", ".tmp");
        try {
            List<String> rows = next.values().stream()
                .map(i -> i.sku() + "\t" + i.name() + "\t" + i.quantity() + "\t" + i.reorderLevel())
                .toList();
            Files.write(temp, rows, StandardCharsets.UTF_8);
            try {
                Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException ex) {
                Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
            }
            items = next;
        } finally {
            Files.deleteIfExists(temp);
        }
    }
}
