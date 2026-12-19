package io.github.tlm.folia.api.paper;

import io.papermc.paper.command.brigadier.CommandSourceStack;

import java.util.Collection;
import java.util.List;

/** A subcommand of /tlm. The dispatcher checks the root and optional extra permission. */
public interface MaidCommand {
    String name();
    String description();
    void execute(CommandSourceStack source, String[] args);

    default boolean playerOnly() { return false; }
    default String permission() { return null; }
    default String usage() { return "/tlm " + name(); }
    default List<String> aliases() { return List.of(); }
    default Collection<String> suggest(CommandSourceStack source, String[] args) { return List.of(); }
}
