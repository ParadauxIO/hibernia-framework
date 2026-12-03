package io.paradaux.hibernia.framework.usher;

import io.papermc.paper.connection.PlayerConfigurationConnection;
import io.papermc.paper.dialog.DialogResponseView;
import io.papermc.paper.event.player.PlayerCustomClickEvent;
import io.paradaux.hibernia.framework.usher.annotations.Action;
import io.paradaux.hibernia.framework.usher.annotations.Dialog;
import io.paradaux.hibernia.framework.usher.annotations.Screen;
import io.paradaux.hibernia.framework.usher.render.DialogRenderer;
import io.paradaux.hibernia.framework.usher.spi.DialogHandler;
import net.kyori.adventure.audience.Audience;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import org.bukkit.Server;
import org.bukkit.entity.Player;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.PluginManager;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitScheduler;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Click routing and session lifecycle for {@link DialogManager}: buttons are keyed custom clicks, not
 * Paper click callbacks (PaperMC/Paper#13236), so the manager alone decides which clicks are live and
 * drops every reference to a flow once its viewer quits or a newer screen replaces it.
 */
class DialogClickRoutingTest {

    @Dialog("routing")
    static class CountingDialog implements DialogHandler {
        int hits;

        @Screen
        public DialogView main() {
            return DialogView.multiAction("t").button("hit", "hit").exit("close").build();
        }

        @Screen("other")
        public DialogView other() {
            return DialogView.multiAction("t").button("hit", "hit").build();
        }

        @Action("hit")
        public void hit() {
            hits++;
        }
    }

    private JavaPlugin plugin;
    private Server server;
    private BukkitScheduler scheduler;
    private PluginManager pluginManager;
    private Player player;
    private CapturingRenderer renderer;
    private CountingDialog handler;
    private DialogManager manager;

    @BeforeEach
    void setUp() {
        plugin = mock(JavaPlugin.class);
        server = mock(Server.class);
        scheduler = mock(BukkitScheduler.class);
        pluginManager = mock(PluginManager.class);
        player = mock(Player.class);
        when(plugin.getServer()).thenReturn(server);
        when(plugin.getLogger()).thenReturn(mock(Logger.class));
        when(server.getScheduler()).thenReturn(scheduler);
        when(server.getPluginManager()).thenReturn(pluginManager);
        when(server.isPrimaryThread()).thenReturn(true);
        when(player.getUniqueId()).thenReturn(UUID.randomUUID());

        renderer = new CapturingRenderer();
        handler = new CountingDialog();
        manager = new DialogManager(plugin, Set.of(handler), Set.of(), renderer);
    }

    @Test
    void renderedButtons_useNamespacedCustomClickIds() {
        manager.open(player, CountingDialog.class, null);

        Key id = hitId();
        assertEquals("hibernia", id.namespace());
        assertTrue(id.value().startsWith("usher/"));
    }

    @Test
    void open_registersClickListenerOnce() {
        manager.open(player, CountingDialog.class, null);
        manager.open(player, CountingDialog.class, null);

        verify(pluginManager, times(1)).registerEvents(manager, plugin);
    }

    @Test
    void click_onCurrentScreen_dispatches() {
        manager.open(player, CountingDialog.class, null);

        click(hitId());

        assertEquals(1, handler.hits);
    }

    @Test
    void click_sameButtonTwiceInOneRender_firesOnce() {
        manager.open(player, CountingDialog.class, null);
        Key id = hitId();

        click(id);
        click(id);

        assertEquals(1, handler.hits);
    }

    @Test
    void click_fromSupersededScreen_isIgnored() {
        DialogFlow flow = manager.open(player, CountingDialog.class, null);
        Key stale = hitId();
        flow.open("other");
        assertNotEquals(stale, hitId());

        click(stale);
        assertEquals(0, handler.hits);

        click(hitId());
        assertEquals(1, handler.hits);
    }

    @Test
    void reRender_issuesFreshIdsSoTheSameButtonFiresAgain() {
        DialogFlow flow = manager.open(player, CountingDialog.class, null);
        click(hitId());
        flow.refresh();
        click(hitId());

        assertEquals(2, handler.hits);
    }

    @Test
    void quit_dropsSessionAndRetiresFlow() {
        DialogFlow flow = manager.open(player, CountingDialog.class, null);
        Key id = hitId();
        int shown = renderer.shown;

        manager.onQuit(new PlayerQuitEvent(player, Component.empty(), PlayerQuitEvent.QuitReason.DISCONNECTED));
        click(id);
        flow.refresh();   // e.g. a late await() completion after the player left
        flow.close();

        assertEquals(0, handler.hits);
        assertEquals(shown, renderer.shown);   // nothing re-rendered, so no session re-created
        assertEquals(0, renderer.closes);
    }

    @Test
    void quit_withoutSession_isNoOp() {
        manager.onQuit(new PlayerQuitEvent(player, Component.empty(), PlayerQuitEvent.QuitReason.DISCONNECTED));
        assertEquals(0, renderer.shown);
    }

    @Test
    void close_dropsSession() {
        DialogFlow flow = manager.open(player, CountingDialog.class, null);
        Key id = hitId();

        flow.close();
        click(id);

        assertEquals(0, handler.hits);
        assertEquals(1, renderer.closes);
    }

    @Test
    void newerFlow_supersedesOlderFlow() {
        DialogFlow older = manager.open(player, CountingDialog.class, null);
        Key olderId = hitId();
        DialogFlow newer = manager.open(player, CountingDialog.class, null);
        int shown = renderer.shown;

        older.refresh();
        older.close();    // must not close the newer dialog
        click(olderId);
        assertEquals(shown, renderer.shown);
        assertEquals(0, renderer.closes);
        assertEquals(0, handler.hits);

        click(hitId());
        assertEquals(1, handler.hits);
        newer.close();
        assertEquals(1, renderer.closes);
    }

    @Test
    void renderFailure_keepsPreviousScreenLive() {
        DialogFlow flow = manager.open(player, CountingDialog.class, null);
        Key id = hitId();
        renderer.failNext = true;

        assertThrows(IllegalStateException.class, () -> flow.open("other"));
        click(id);

        assertEquals(1, handler.hits);
    }

    @Test
    void malformedOrForeignIds_areIgnored() {
        manager.open(player, CountingDialog.class, null);
        String value = hitId().value();                       // usher/<token>/<index>
        String token = value.substring("usher/".length(), value.lastIndexOf('/'));

        click(Key.key("other", value));                       // foreign namespace
        click(Key.key("hibernia", "menus/" + token + "/0"));  // foreign prefix
        click(Key.key("hibernia", "usher/" + token));         // no index
        click(Key.key("hibernia", "usher/" + token + "/x"));  // non-numeric index
        click(Key.key("hibernia", "usher/" + token + "/-1")); // negative index
        click(Key.key("hibernia", "usher/" + token + "/9"));  // out of range
        click(Key.key("hibernia", "usher/deadbeef/0"));       // wrong token

        assertEquals(0, handler.hits);
    }

    @Test
    void click_fromPlayerWithoutSession_isIgnored() {
        manager.open(player, CountingDialog.class, null);
        Key id = hitId();
        Player stranger = mock(Player.class);
        when(stranger.getUniqueId()).thenReturn(UUID.randomUUID());

        manager.onCustomClick(ClickEvents.click(stranger, id, mock(DialogResponseView.class)));

        assertEquals(0, handler.hits);
    }

    @Test
    void click_fromConfigurationConnection_isIgnored() {
        manager.open(player, CountingDialog.class, null);
        PlayerCustomClickEvent event = mock(PlayerCustomClickEvent.class);
        when(event.getIdentifier()).thenReturn(hitId());
        when(event.getCommonConnection()).thenReturn(mock(PlayerConfigurationConnection.class));

        manager.onCustomClick(event);

        assertEquals(0, handler.hits);
    }

    @Test
    void click_offMainThread_isDispatchedOnMainThread() {
        manager.open(player, CountingDialog.class, null);
        List<Runnable> scheduled = new ArrayList<>();
        when(server.isPrimaryThread()).thenReturn(false);
        doAnswer(inv -> {
            scheduled.add(inv.getArgument(1));
            return null;
        }).when(scheduler).runTask(any(JavaPlugin.class), any(Runnable.class));

        click(hitId());
        assertEquals(0, handler.hits);

        scheduled.forEach(Runnable::run);
        assertEquals(1, handler.hits);
    }

    @Test
    void noOpen_meansNoListenerRegistration() {
        verify(pluginManager, never()).registerEvents(any(), any());
    }

    // ── helpers ─────────────────────────────────────────────────────────────────

    private Key hitId() {
        return renderer.ids.get(0);   // first button on every screen above is "hit"
    }

    private void click(Key id) {
        manager.onCustomClick(ClickEvents.click(player, id, mock(DialogResponseView.class)));
    }

    /** Binds every button at show time, in screen order, the way {@code PaperDialogRenderer} does. */
    static final class CapturingRenderer implements DialogRenderer {
        final List<Key> ids = new ArrayList<>();
        int shown;
        int closes;
        boolean failNext;

        @Override
        public void show(Audience viewer, DialogView view, Function<Text, Component> text,
                         Function<ButtonSpec, Key> clickIds) {
            if (failNext) {
                failNext = false;
                throw new IllegalStateException("render failed");
            }
            shown++;
            ids.clear();
            view.buttons().forEach(b -> ids.add(clickIds.apply(b)));
            if (view.exitButton() != null) ids.add(clickIds.apply(view.exitButton()));
        }

        @Override
        public void close(Audience viewer) {
            closes++;
        }
    }
}
