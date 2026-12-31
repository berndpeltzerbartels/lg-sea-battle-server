package de.kuestenkrieg.game;

/** Detached vehicle at destruction; the fleet's later respawn cannot change this wreck. */
record Wreck(
    String id, double sunkAt, Vehicle ship, double sinkDepth, double sinkSeconds, int sinkSide) {
  Wreck(String id, double sunkAt, Vehicle ship) {
    this(
        id,
        sunkAt,
        ship,
        WreckPhysics.SINK_DEPTH,
        WreckPhysics.DURATION,
        sinkSide(ship));
  }

  /** A listing freighter goes down over its low side (positive heel = starboard down = negative roll). */
  private static int sinkSide(Vehicle ship) {
    if (ship instanceof Freighter f && f.heelDegrees() != 0) return f.heelDegrees() > 0 ? -1 : 1;
    return ship.id().hashCode() % 2 == 0 ? 1 : -1;
  }

  ShipWreckSnapshot snapshot() {
    return new ShipWreckSnapshot(id, sunkAt, ship.snapshot(), sinkDepth, sinkSeconds, sinkSide);
  }
}
