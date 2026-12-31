package de.kuestenkrieg.game;

import static org.junit.jupiter.api.Assertions.*;

import java.util.*;
import org.junit.jupiter.api.Test;

/** A freighter that runs onto the coast backs off and sails on instead of standing there for good. */
class FreighterAgroundTest {
  @Test
  void noFreighterStandsStillForLongInTwentyMinutes() {
    for (String setup : List.of("default", "dense-land")) {
      GameSession session = new GameSession(new DefaultGameSetupFactory(new WorldMapService()).setup(setup, List.of()));
      var radar = new RadarService();
      var navigation = new NavigationService();
      Map<String, Vector2> last = new HashMap<>();
      Map<String, Integer> stillSeconds = new HashMap<>();
      int longest = 0;
      for (int tick = 0; tick < 12000; tick++) {
        session.update(.1, radar, navigation, session.worldMap());
        if (tick % 10 != 0) continue;
        for (Vehicle v : session.calculationShips()) {
          if (!(v instanceof Freighter) || !"active".equals(v.state())) { last.remove(v.id()); stillSeconds.remove(v.id()); continue; }
          Vector2 before = last.put(v.id(), v.position());
          int still = before != null && before.distanceTo(v.position()) < .5 ? stillSeconds.merge(v.id(), 1, Integer::sum) : 0;
          stillSeconds.put(v.id(), still);
          longest = Math.max(longest, still);
        }
      }
      System.out.printf(Locale.ROOT, "Freighters on %s, 20 minutes: longest standstill %d s%n", setup, longest);
      assertTrue(longest <= 20, setup + ": a freighter stood still for " + longest + " s");
    }
  }
}
