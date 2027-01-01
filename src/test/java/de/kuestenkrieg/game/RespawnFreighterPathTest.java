package de.kuestenkrieg.game;

import static org.junit.jupiter.api.Assertions.*;

import java.util.*;
import org.junit.jupiter.api.Test;

/** No ship is set down in the path of a freighter, which it could neither ram nor get out of the way of. */
class RespawnFreighterPathTest {
  @Test
  void theFreighterPathCoversTheLaneAheadButNotTheSides() {
    GameSession session = new GameSession(new DefaultGameSetupFactory(new WorldMapService()).setup("default", List.of()));
    Freighter freighter = session.calculationShips().stream().filter(Freighter.class::isInstance)
        .map(Freighter.class::cast).findFirst().orElseThrow();
    Vector2 bow = Vector2.fromHeading(freighter.heading());
    Vector2 beam = new Vector2(bow.z(), -bow.x());
    assertTrue(GameSession.inFreighterPath(freighter, freighter.position().add(bow.scale(400))));
    assertTrue(GameSession.inFreighterPath(freighter, freighter.position().add(bow.scale(200)).add(beam.scale(80))));
    assertFalse(GameSession.inFreighterPath(freighter, freighter.position().add(beam.scale(200))));
    assertFalse(GameSession.inFreighterPath(freighter, freighter.position().add(bow.scale(-200))));
  }

  @Test
  void noRespawnLandsInAFreighterPathInTwentyMinutes() {
    for (String setup : List.of("default", "dense-land")) {
      GameSession session = new GameSession(new DefaultGameSetupFactory(new WorldMapService()).setup(setup, List.of()));
      var radar = new RadarService();
      var navigation = new NavigationService();
      Map<String, String> states = new HashMap<>();
      int respawns = 0, inPath = 0;
      for (int tick = 0; tick < 12000; tick++) {
        session.update(.1, radar, navigation, session.worldMap());
        List<Vehicle> ships = session.calculationShips();
        for (Vehicle v : ships) {
          String before = states.put(v.id(), v.state());
          if (v instanceof Freighter || !"sunk".equals(before) || !"active".equals(v.state())) continue;
          respawns++;
          for (Vehicle f : ships)
            if ("active".equals(f.state()) && GameSession.inFreighterPath(f, v.position())) inPath++;
        }
      }
      System.out.printf(Locale.ROOT, "Respawns on %s, 20 minutes: %d, in a freighter path %d%n", setup, respawns, inPath);
      assertTrue(respawns > 0, setup);
      assertEquals(0, inPath, setup);
    }
  }
}
