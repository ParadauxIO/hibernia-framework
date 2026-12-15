package io.paradaux.hibernia.framework.commander;

import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

/**
 * Per-plugin in-flight lookups. A result is shared only while loading, never cached across
 * changes to access or state. A timeout does not free a worker slot until the query exits.
 */
public final class SuggestionQueries {
    private final Executor serverThread;
    private final Executor worker;
    private final Semaphore slots = new Semaphore(32);
    private final Map<Object, CompletableFuture<List<String>>> pending = new ConcurrentHashMap<>();

    /** Use this plugin's scheduler for roster snapshots and background work. */
    public SuggestionQueries(Plugin plugin) {
        this(task -> plugin.getServer().getScheduler().runTask(plugin, task),
                task -> plugin.getServer().getScheduler().runTaskAsynchronously(plugin, task));
    }

    SuggestionQueries(Executor serverThread, Executor worker) {
        this.serverThread = serverThread;
        this.worker = worker;
    }

    /** Immutable player identity, safe to carry into a background query. */
    public record Online(UUID id, String name) {}

    /** Snapshot players on the server thread, applying the sender's visibility rules. */
    public CompletableFuture<List<Online>> visible(CommandSender sender) {
        return CompletableFuture.supplyAsync(() -> org.bukkit.Bukkit.getOnlinePlayers().stream()
                        .filter(p -> !(sender instanceof Player viewer) || viewer.canSee(p))
                        .map(p -> new Online(p.getUniqueId(), p.getName())).toList(),
                serverThread);
    }

    /**
     * Key by actor, operation, scope and every prior argument used in the query.
     * Apply prefix filtering afterwards so simultaneous keystrokes can share work.
     */
    public CompletableFuture<List<String>> query(Object key, Supplier<List<String>> lookup) {
        var result = pending.computeIfAbsent(key, ignored -> {
            if (!slots.tryAcquire()) return CompletableFuture.completedFuture(List.of());
            try {
                return CompletableFuture.supplyAsync(() -> {
                    try {
                        return List.copyOf(lookup.get());
                    } finally {
                        slots.release();
                    }
                }, worker)
                        .completeOnTimeout(List.of(), 2, TimeUnit.SECONDS);
            } catch (RuntimeException error) {
                slots.release();
                return CompletableFuture.failedFuture(error);
            }
        });
        return result.whenComplete((values, error) -> pending.remove(key, result))
                .exceptionally(error -> List.of());
    }
}
