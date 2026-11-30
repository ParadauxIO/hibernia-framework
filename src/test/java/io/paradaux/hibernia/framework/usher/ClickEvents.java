package io.paradaux.hibernia.framework.usher;

import io.papermc.paper.connection.PlayerGameConnection;
import io.papermc.paper.dialog.DialogResponseView;
import io.papermc.paper.event.player.PlayerCustomClickEvent;
import net.kyori.adventure.key.Key;
import org.bukkit.entity.Player;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Builds the {@link PlayerCustomClickEvent} a client sends when it clicks a dialog button. */
final class ClickEvents {

    private ClickEvents() {
    }

    static PlayerCustomClickEvent click(Player player, Key id, DialogResponseView view) {
        PlayerGameConnection connection = mock(PlayerGameConnection.class);
        when(connection.getPlayer()).thenReturn(player);
        PlayerCustomClickEvent event = mock(PlayerCustomClickEvent.class);
        when(event.getIdentifier()).thenReturn(id);
        when(event.getCommonConnection()).thenReturn(connection);
        when(event.getDialogResponseView()).thenReturn(view);
        return event;
    }
}
