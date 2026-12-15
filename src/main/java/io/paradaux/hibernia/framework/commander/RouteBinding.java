package io.paradaux.hibernia.framework.commander;

import io.paradaux.hibernia.framework.commander.annotations.Async;

import java.lang.reflect.Method;
import java.util.List;

/**
 * A validated binding of a handler method to a route: its parsed path, bound
 * parameters, effective permission, description and async flag. Package-private with
 * package-visible fields so the orchestrator, tree-builder and extractor read it
 * directly.
 */
class RouteBinding {
    final Object instance;
    final Method method;
    final List<Segment> path;
    final List<Param> params;
    final String permission;
    final String description;
    final String rawPattern;
    final boolean async;

    RouteBinding(Object instance, Method method, List<Segment> path, List<Param> params,
                 String permission, String description, String rawPattern) {
        this.instance = instance;
        this.method = method;
        this.path = path;
        this.params = params;
        this.permission = permission;
        this.description = description;
        this.rawPattern = rawPattern;
        this.method.setAccessible(true);
        this.async = method.isAnnotationPresent(Async.class);
    }

    boolean visible(org.bukkit.command.CommandSender sender, String classPermission) {
        return (classPermission == null || sender.hasPermission(classPermission))
                && (permission == null || sender.hasPermission(permission))
                && params.stream().noneMatch(p -> p.sender && !p.type.isInstance(sender))
                && (!(instance instanceof io.paradaux.hibernia.framework.commander.spi.RouteVisibility guard)
                    || guard.visible(sender, rawPattern));
    }

    /** Human-readable identifier for diagnostics (conflict messages, error logging). */
    String describe() {
        return method.getDeclaringClass().getSimpleName() + "#" + method.getName()
                + " (route '" + rawPattern + "')";
    }
}
