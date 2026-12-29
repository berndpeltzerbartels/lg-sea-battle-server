package de.kuestenkrieg.game;

/**
 * The running depth set on a ship's torpedoes before the shot, as on the depth gear of the time.
 * Flat torpedoes hit every surface hull; deep ones pass under all of them and hit a submarine at
 * periscope depth in its hull. A deeply submerged submarine always fires at its own depth.
 */
public enum TorpedoRunDepth {
    FLAT("flat"),
    DEEP("deep");

    private final String id;

    TorpedoRunDepth(String id) {
        this.id = id;
    }

    public String id() {
        return id;
    }

    /** Unknown or missing values mean flat, the depth every ship used before the setting existed. */
    public static TorpedoRunDepth from(String id) {
        return DEEP.id.equals(id) ? DEEP : FLAT;
    }
}
