package dev.meak.seabattle;

import dev.meak.boot.MeakBootApplication;
import dev.meak.boot.MeakBootRunner;

@MeakBootApplication
public class SeaBattleApplication {

    public static void main(String[] args) {
        // Keep the same 40-vehicle fleet for IDE, Gradle and production starts.
        if (System.getProperty("seaBattle.localFleetTrial") == null) {
            System.setProperty("seaBattle.localFleetTrial", "true");
        }
        MeakBootRunner.run(SeaBattleApplication.class, args);
    }
}
