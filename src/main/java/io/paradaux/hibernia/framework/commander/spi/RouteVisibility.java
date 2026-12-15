package io.paradaux.hibernia.framework.commander.spi;

import org.bukkit.command.CommandSender;

/** Optional, non-blocking checks for route discovery. Handlers still enforce access at execution. */
public interface RouteVisibility {
    /** Return whether the sender may discover this route through help and command completion. */
    boolean visible(CommandSender sender, String pattern);
}
