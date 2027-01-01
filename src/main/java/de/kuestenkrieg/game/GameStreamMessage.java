package de.kuestenkrieg.game;

public record GameStreamMessage(
        String type,
        GameSnapshot state,
        CrewService.View crew,
        /** Every person in the game, independent of ships: the activity list. */
        java.util.List<CrewService.RosterEntry> players
) {
    public GameStreamMessage(String type, GameSnapshot state) { this(type, state, null, null); }
    public GameStreamMessage(String type, GameSnapshot state, CrewService.View crew) { this(type, state, crew, null); }
}
