package de.kuestenkrieg.game;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

class ShipDesignationsTest {
  private static Vehicle vehicle(String type, String id, String team) {
    return Vehicle.create(type, id, team, new Vector2(0, 0), 0, "bot");
  }

  @Test
  void aHullKeepsItsNameAndAConvertedHullTheSameNumber() {
    var names = new ShipDesignations();
    Vehicle boat = vehicle("torpedo-boat", "dark-S11", "dark");
    assertEquals("S 91", names.assign(boat));
    assertEquals("S 91", names.assign(boat), "Asked again, the name stays");
    Vehicle destroyer = boat.convertedTo(Destroyer.TYPE);
    assertEquals("Z 91", names.assign(destroyer), "Never an S in front of a destroyer");
    assertEquals("S 91", names.assign(destroyer.convertedTo("torpedo-boat")), "Back to its old type, its old name");
    assertEquals("Z 91", names.assign(vehicle(Destroyer.TYPE, "dark-S11", "dark")), "A new object for the same hull");
  }

  @Test
  void twoHullsNeverShareAName() {
    var names = new ShipDesignations();
    assertEquals("S 53", names.assign(vehicle("torpedo-boat", "light-S3", "light")));
    assertEquals("S 54", names.assign(vehicle("torpedo-boat", "light-R3", "light")), "A reinforcement numbered like a first-line boat");
    assertEquals("H 51", names.assign(vehicle(Freighter.TYPE, "light-H1", "light")));
    assertEquals("U 81", names.assign(vehicle("submarine", "dark-U1", "dark")));
    assertEquals("S 113", names.assign(vehicle("torpedo-boat", "green-S3", "green")), "Other colours count on their own");
  }

  @Test
  void theSnapshotCarriesTheNameOfEveryShip() {
    var session = new GameSession(new DefaultGameSetupFactory(new WorldMapService()).defaultSetup());
    GameSnapshot snapshot = session.snapshot();
    assertTrue(snapshot.ships().stream().allMatch(ship -> ship.designation() != null && ship.designation().matches("[SZHUF] \\d+")),
        "Every ship is named by the server");
    assertEquals(snapshot.ships().size(), snapshot.ships().stream().map(s -> s.teamId() + s.designation()).distinct().count(),
        "No two ships of one colour share a name");
    VehicleSnapshot destroyer = snapshot.ships().stream().filter(s -> Destroyer.TYPE.equals(s.vehicleType())).findFirst().orElseThrow();
    assertTrue(destroyer.designation().startsWith("Z "), destroyer.designation());
  }
}
