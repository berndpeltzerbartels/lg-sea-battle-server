package de.kuestenkrieg.webapp.gameconfig;

import dev.meak.ddl.Change;
import dev.meak.ddl.ChangeSet;
import dev.meak.ddl.DDL;
import java.util.List;

import static de.kuestenkrieg.webapp.gameconfig.GameConfigParameterType.*;

@ChangeSet(value = "sea-battle-game-config", dependsOn = "sea-battle-schema")
class GameConfigSchema {
    @Change("001-create-game-config-parameters")
    void createParameters(DDL ddl) {
        var table = ddl.createTableIfNotExists("game_config_parameters");
        table.addColumn("id").varchar(160).notNull().primaryKey();
        table.addColumn("parameter_group").varchar(80).notNull();
        table.addColumn("parameter_type").varchar(40).notNull();
        table.addColumn("name").varchar(100).notNull();
        table.addColumn("title").varchar(255).notNull();
        table.addColumn("description").text().notNull();
        table.addColumn("parameter_value").varchar(255).notNull();
    }

    @Change("002-seed-torpedo-boat-bot")
    void seedTorpedoBoatBot(DDL ddl) {
        // Snapshot of the current constants. Migration defaults must not change with future tuning.
        // Loaded into the runtime configuration at startup and on refresh. Distances use world units.
        insertDefault(ddl, "AIM_RESPONSE", NUMBER, "0.40", "Einlenken beim Zielen",
                "Teiler der Winkelkorrektur beim Torpedozielen. Größer bedeutet schwächeres Einlenken; kleiner bedeutet schnelleres Ausrichten.");
        insertDefault(ddl, "AIM_TURN_DAMPING", NUMBER, "0.45", "Dämpfung beim Zielen",
                "Gewichtung der Differenz zwischen benötigter und tatsächlicher Drehrate. Bremst die Drehbewegung beim Ausrichten ab.");
        insertDefault(ddl, "AIM_MIN_CORRECTION_ANGLE", ANGLE, "0.0015", "Kleinste Zielkorrektur",
                "Restabweichung in Radiant, oberhalb derer auch bei gerundetem Ruderwert null noch eine kleine Korrektur erfolgt.");
        insertDefault(ddl, "FIRE_ARC", ANGLE, "0.16", "Feuerwinkel",
                "Maximale Winkelabweichung in Radiant links oder rechts vom Vorhaltewinkel für einen normalen Torpedoschuss. Die Trefferbahn wird zusätzlich geprüft.");
        insertDefault(ddl, "CLOSE_FIRE_ARC", ANGLE, "1.15", "Feuerwinkel im Nahbereich",
                "Maximale Winkelabweichung in Radiant im Nahbereich. Erlaubt nur einen Schussversuch; eine tatsächlich passende Torpedobahn bleibt erforderlich.");
        insertDefault(ddl, "FIRE_MIN_RANGE", DISTANCE, "195", "Beginn des normalen Schussbereichs",
                "Untere Distanzgrenze in Welteinheiten für normale Torpedoschüsse. Aktuell 65 mal Modellskalierung 3; Nahbereichsschüsse werden separat geprüft.");
        insertDefault(ddl, "FIRE_MAX_RANGE", DISTANCE, "690", "Maximale Torpedoschussweite",
                "Obere Distanzgrenze für Bot-Torpedoangriffe in Welteinheiten. Aktuell 230 mal Modellskalierung 3; nicht die gesamte Laufweite des Torpedos.");
        insertDefault(ddl, "CLOSE_FIRE_RANGE", DISTANCE, "435", "Schussbereich für Nahangriffe",
                "Bis zu dieser Distanz in Welteinheiten gilt der Nahbereichs-Feuerwinkel. Aktuell 145 mal Modellskalierung 3.");
        insertDefault(ddl, "TORPEDO_COOLDOWN_MIN", SECONDS, "10.5", "Minimale Torpedopause",
                "Grundpause in Sekunden nach einem abgefeuerten Torpedo. Dazu kommt der bootsabhängige Zusatz.");
        insertDefault(ddl, "TORPEDO_COOLDOWN_VARIATION", SECONDS, "3.0", "Zusätzliche Torpedopause",
                "Maximaler bootsabhängiger Zuschlag zur Torpedopause in Sekunden. Mit dem aktuellen Grundwert ergeben sich 10,5 bis 13,5 Sekunden.");
        insertDefault(ddl, "APPROACH_SLOW_RANGE", DISTANCE, "230", "Distanz zum langsameren Annähern",
                "Distanzgrenze in Welteinheiten für die langsamere Annäherung im Angriff. Die konkrete Fahrstufe hängt zusätzlich von Zieltyp und Nahkampfsituation ab.");
        insertDefault(ddl, "CLOSE_MANEUVER_RANGE", DISTANCE, "130", "Nahkampf-Manövrierbereich",
                "Innerhalb dieser Distanz in Welteinheiten entscheidet der Zielwinkel stärker über die Angriffsgeschwindigkeit.");
        insertDefault(ddl, "RADAR_INTERCEPT_RANGE", DISTANCE, "360", "Distanz für schnelle Annäherung",
                "Distanzgrenze in Welteinheiten für schnelle Annäherung an menschliche Oberflächenziele. Andere Regeln, etwa Vollgas ab einem Radarring, haben Vorrang.");
        insertDefault(ddl, "RAM_RANGE", DISTANCE, "102", "Rammangriffsbereich",
                "Nahbereich in Welteinheiten für die Geschwindigkeitsregel beim Rammen. Aktuell 34 mal Modellskalierung 3.");
        insertDefault(ddl, "HUMAN_TARGET_PRIORITY_CLEARANCE", DISTANCE, "320", "Spielerbevorzugung gegenüber Bot-Zielen",
                "Ist kein gegnerischer Bot innerhalb dieser Distanz in Welteinheiten, wird ein erkanntes menschliches Ziel bevorzugt ausgewählt.");
        insertDefault(ddl, "TARGET_PREFERRED_ATTACKERS", NUMBER, "2", "Bevorzugte Angreiferzahl je Ziel",
                "Ab dieser Zahl bereits zugeteilter Angreifer wird eine passende Alternative gesucht. Spielerbevorzugung und U-Boot-Jagd behalten ihre Regeln.");
        insertDefault(ddl, "TARGET_ALTERNATIVE_DISTANCE_FACTOR", NUMBER, "1.3", "Entfernungsspielraum für Alternativziele",
                "Ein alternatives Ziel darf höchstens diesen Faktor weiter entfernt sein als die erste Wahl. 1,3 entspricht 30 Prozent zusätzlicher Entfernung.");
    }

    @Change("003-seed-fleet-sizes")
    void seedFleetSizes(DDL ddl) {
        insertDefault(ddl, GameConfigParameterGroup.FLEET, "LIGHT_VEHICLES", NUMBER, "20", "Flotte Hell",
                "Sollzahl aller aktiven Fahrzeuge der hellen Partei, einschließlich Spielern und Flugzeugen.");
        insertDefault(ddl, GameConfigParameterGroup.FLEET, "DARK_VEHICLES", NUMBER, "20", "Flotte Dunkel",
                "Sollzahl aller aktiven Fahrzeuge der dunklen Partei, einschließlich Spielern und Flugzeugen.");
    }

    @Change("004-seed-fleet-vehicle-types")
    void seedFleetVehicleTypes(DDL ddl) {
        // Migrate the former total to independent counts without changing its sum.
        String total = "case when regexp_like(parameter_value, '^[0-9]{1,9}$') then cast(parameter_value as integer) else 0 end";
        for (String team : new String[]{"LIGHT", "DARK"}) {
            insertTypeDefault(ddl, team, "SUBMARINES", "U-Boote", "floor((" + total + ") * 0.15)");
            insertTypeDefault(ddl, team, "PLANES", "Flugzeuge", "floor((" + total + ") * 0.05)");
            insertTypeDefault(ddl, team, "TORPEDO_BOATS", "Torpedoboote",
                    "(" + total + ") - floor((" + total + ") * 0.15) - floor((" + total + ") * 0.05)");
        }
        ddl.sql("delete from game_config_parameters where id in ('FLEET.LIGHT_VEHICLES','FLEET.DARK_VEHICLES')");
    }

    private void insertTypeDefault(DDL ddl, String team, String type, String title, String expression) {
        String name = team + "_" + type, id = "FLEET." + name;
        ddl.sql("""
                insert into game_config_parameters
                    (id, parameter_group, parameter_type, name, title, description, parameter_value)
                select '%s', 'FLEET', 'NUMBER', '%s', '%s', 'Sollzahl dieses Fahrzeugtyps in dieser Partei.', cast(cast((%s) as integer) as varchar)
                from game_config_parameters where id = 'FLEET.%s_VEHICLES'
                and not exists (select 1 from game_config_parameters where id = '%s')
                """.formatted(id, name, title, expression, team, id));
    }

    @Change("005-create-game-config-profiles")
    void createProfiles(DDL ddl) {
        var table = ddl.createTableIfNotExists("game_config_profiles");
        table.addColumn("id").varchar(100).notNull().primaryKey();
        table.addColumn("name").varchar(100).notNull();
        table.addColumn("parameter_values").text().notNull();
        table.addColumn("setup_id").varchar(100).notNull();
        table.addColumn("game_mode").varchar(40).notNull();
    }

    @Change("006-unique-profile-names")
    void uniqueProfileNames(DDL ddl) {
        ddl.alterTable("game_config_profiles").addColumn("name_key").varchar(100);
        ddl.sql("update game_config_profiles set name_key=lower(trim(name))");
        ddl.sql("alter table game_config_profiles alter column name_key set not null");
        ddl.sql("create unique index game_config_profiles_name_uq on game_config_profiles(name_key)");
    }

    @Change("007-seed-bot-aim-error")
    void seedAimError(DDL ddl) {
        insertDefault(ddl, "AIM_ERROR_ANGLE", ANGLE, "0.017453292519943295", "Zielungenauigkeit",
                "Maximale absichtliche Zielabweichung in Radiant je Zielvorgang. Bis zum nächsten Schuss stabil. Null bedeutet präzises Zielen. Insel- und Freundschiffprüfung bleiben aktiv.");
    }

    @Change("008-seed-submarine-bot")
    void seedSubmarineBot(DDL ddl) {
        // Historical submarine defaults, not live torpedo-boat settings.
        // Reuse the seed definitions only to create independent rows in the other group.
        seedSubmarineCombat(ddl);
        insertDefault(ddl, GameConfigParameterGroup.SUBMARINE_BOT, "DIVE_RANGE", DISTANCE, "500", "Sehrohrtiefe ab Gegnernähe", "Unabhängige Einstellung für die U-Boot-Bots.");
        insertDefault(ddl, GameConfigParameterGroup.SUBMARINE_BOT, "DEEP_RANGE", DISTANCE, "130", "Tieftauchen und Flucht bei Gegnernähe", "Unabhängige Einstellung für die U-Boot-Bots.");
        insertDefault(ddl, GameConfigParameterGroup.SUBMARINE_BOT, "SAFE_RANGE", DISTANCE, "220", "Sicherheitsabstand beim Tieftauchen", "Unabhängige Einstellung für die U-Boot-Bots.");
        insertDefault(ddl, GameConfigParameterGroup.SUBMARINE_BOT, "SHOT_ASCENT_RANGE", DISTANCE, "180", "Mindestabstand für Auftauchen zum Schuss", "Unabhängige Einstellung für die U-Boot-Bots.");
        insertDefault(ddl, GameConfigParameterGroup.SUBMARINE_BOT, "SURFACE_RANGE", DISTANCE, "650", "Auftauchen ohne nahen Gegner", "Unabhängige Einstellung für die U-Boot-Bots.");
        insertDefault(ddl, GameConfigParameterGroup.SUBMARINE_BOT, "ATTACK_MIN_RANGE", DISTANCE, "250", "Unterer Angriffsabstand", "Unabhängige Einstellung für die U-Boot-Bots.");
        insertDefault(ddl, GameConfigParameterGroup.SUBMARINE_BOT, "ATTACK_MAX_RANGE", DISTANCE, "400", "Oberer Angriffsabstand", "Unabhängige Einstellung für die U-Boot-Bots.");
        insertDefault(ddl, GameConfigParameterGroup.SUBMARINE_BOT, "AIM_TOLERANCE", ANGLE, "0.002617993877991494", "Zielabweichung für Fahrtstopp", "Unabhängige Einstellung für die U-Boot-Bots.");
        insertDefault(ddl, GameConfigParameterGroup.SUBMARINE_BOT, "AIRCRAFT_MEMORY_SECONDS", SECONDS, "10", "Erinnerung an Flugzeuggefahr", "Unabhängige Einstellung für die U-Boot-Bots.");
        insertDefault(ddl, GameConfigParameterGroup.SUBMARINE_BOT, "UNDERWATER_CONTACT_RANGE", DISTANCE, "849.555", "Kontaktweite unter Wasser", "Unabhängige Einstellung für die U-Boot-Bots.");
    }

    private void seedSubmarineCombat(DDL ddl) {
        insertDefault(ddl, GameConfigParameterGroup.SUBMARINE_BOT, "AIM_RESPONSE", NUMBER, "0.40", "Einlenken beim Zielen",
                "Teiler der Winkelkorrektur beim Torpedozielen. Größer bedeutet schwächeres Einlenken; kleiner bedeutet schnelleres Ausrichten.");
        insertDefault(ddl, GameConfigParameterGroup.SUBMARINE_BOT, "AIM_TURN_DAMPING", NUMBER, "0.45", "Dämpfung beim Zielen",
                "Gewichtung der Differenz zwischen benötigter und tatsächlicher Drehrate. Bremst die Drehbewegung beim Ausrichten ab.");
        insertDefault(ddl, GameConfigParameterGroup.SUBMARINE_BOT, "AIM_MIN_CORRECTION_ANGLE", ANGLE, "0.0015", "Kleinste Zielkorrektur",
                "Restabweichung in Radiant, oberhalb derer auch bei gerundetem Ruderwert null noch eine kleine Korrektur erfolgt.");
        insertDefault(ddl, GameConfigParameterGroup.SUBMARINE_BOT, "FIRE_ARC", ANGLE, "0.16", "Feuerwinkel",
                "Maximale Winkelabweichung in Radiant links oder rechts vom Vorhaltewinkel für einen normalen Torpedoschuss. Die Trefferbahn wird zusätzlich geprüft.");
        insertDefault(ddl, GameConfigParameterGroup.SUBMARINE_BOT, "CLOSE_FIRE_ARC", ANGLE, "1.15", "Feuerwinkel im Nahbereich",
                "Maximale Winkelabweichung in Radiant im Nahbereich. Erlaubt nur einen Schussversuch; eine tatsächlich passende Torpedobahn bleibt erforderlich.");
        insertDefault(ddl, GameConfigParameterGroup.SUBMARINE_BOT, "FIRE_MIN_RANGE", DISTANCE, "195", "Beginn des normalen Schussbereichs",
                "Untere Distanzgrenze in Welteinheiten für normale Torpedoschüsse. Aktuell 65 mal Modellskalierung 3; Nahbereichsschüsse werden separat geprüft.");
        insertDefault(ddl, GameConfigParameterGroup.SUBMARINE_BOT, "FIRE_MAX_RANGE", DISTANCE, "690", "Maximale Torpedoschussweite",
                "Obere Distanzgrenze für Bot-Torpedoangriffe in Welteinheiten. Aktuell 230 mal Modellskalierung 3; nicht die gesamte Laufweite des Torpedos.");
        insertDefault(ddl, GameConfigParameterGroup.SUBMARINE_BOT, "CLOSE_FIRE_RANGE", DISTANCE, "435", "Schussbereich für Nahangriffe",
                "Bis zu dieser Distanz in Welteinheiten gilt der Nahbereichs-Feuerwinkel. Aktuell 145 mal Modellskalierung 3.");
        insertDefault(ddl, GameConfigParameterGroup.SUBMARINE_BOT, "TORPEDO_COOLDOWN_MIN", SECONDS, "10.5", "Minimale Torpedopause",
                "Grundpause in Sekunden nach einem abgefeuerten Torpedo. Dazu kommt der bootsabhängige Zusatz.");
        insertDefault(ddl, GameConfigParameterGroup.SUBMARINE_BOT, "TORPEDO_COOLDOWN_VARIATION", SECONDS, "3.0", "Zusätzliche Torpedopause",
                "Maximaler bootsabhängiger Zuschlag zur Torpedopause in Sekunden. Mit dem aktuellen Grundwert ergeben sich 10,5 bis 13,5 Sekunden.");
        insertDefault(ddl, GameConfigParameterGroup.SUBMARINE_BOT, "APPROACH_SLOW_RANGE", DISTANCE, "230", "Distanz zum langsameren Annähern",
                "Distanzgrenze in Welteinheiten für die langsamere Annäherung im Angriff. Die konkrete Fahrstufe hängt zusätzlich von Zieltyp und Nahkampfsituation ab.");
        insertDefault(ddl, GameConfigParameterGroup.SUBMARINE_BOT, "CLOSE_MANEUVER_RANGE", DISTANCE, "130", "Nahkampf-Manövrierbereich",
                "Innerhalb dieser Distanz in Welteinheiten entscheidet der Zielwinkel stärker über die Angriffsgeschwindigkeit.");
        insertDefault(ddl, GameConfigParameterGroup.SUBMARINE_BOT, "RADAR_INTERCEPT_RANGE", DISTANCE, "360", "Distanz für schnelle Annäherung",
                "Distanzgrenze in Welteinheiten für schnelle Annäherung an menschliche Oberflächenziele. Andere Regeln, etwa Vollgas ab einem Radarring, haben Vorrang.");
        insertDefault(ddl, GameConfigParameterGroup.SUBMARINE_BOT, "RAM_RANGE", DISTANCE, "102", "Rammangriffsbereich",
                "Nahbereich in Welteinheiten für die Geschwindigkeitsregel beim Rammen. Aktuell 34 mal Modellskalierung 3.");
        insertDefault(ddl, GameConfigParameterGroup.SUBMARINE_BOT, "HUMAN_TARGET_PRIORITY_CLEARANCE", DISTANCE, "320", "Spielerbevorzugung gegenüber Bot-Zielen",
                "Ist kein gegnerischer Bot innerhalb dieser Distanz in Welteinheiten, wird ein erkanntes menschliches Ziel bevorzugt ausgewählt.");
        insertDefault(ddl, GameConfigParameterGroup.SUBMARINE_BOT, "TARGET_PREFERRED_ATTACKERS", NUMBER, "2", "Bevorzugte Angreiferzahl je Ziel",
                "Ab dieser Zahl bereits zugeteilter Angreifer wird eine passende Alternative gesucht. Spielerbevorzugung und U-Boot-Jagd behalten ihre Regeln.");
        insertDefault(ddl, GameConfigParameterGroup.SUBMARINE_BOT, "TARGET_ALTERNATIVE_DISTANCE_FACTOR", NUMBER, "1.3", "Entfernungsspielraum für Alternativziele",
                "Ein alternatives Ziel darf höchstens diesen Faktor weiter entfernt sein als die erste Wahl. 1,3 entspricht 30 Prozent zusätzlicher Entfernung.");
        insertDefault(ddl, GameConfigParameterGroup.SUBMARINE_BOT, "AIM_ERROR_ANGLE", ANGLE, "0", "Zielungenauigkeit",
                "Maximale Zielabweichung in Radiant, stabil pro Zielvorgang. Null bedeutet präzises Zielen.");
    }

    // Change 011 belonged to the torpedo running depth (archived on archive/torpedo-run-depth). It stays
    // unchanged because databases have already run it; change 012 removes its parameter again.
    @Change("011-seed-submarine-periscope-aim-error")
    void seedPeriscopeAimError(DDL ddl) {
        insertDefault(ddl, GameConfigParameterGroup.SUBMARINE_BOT, "PERISCOPE_AIM_ERROR_ANGLE", ANGLE, "0.3490658503988659",
                "Zielungenauigkeit gegen U-Boote auf Sehrohrtiefe",
                "Maximale absichtliche Zielabweichung, wenn ein U-Boot-Bot mit tief eingestelltem Torpedo auf ein U-Boot auf Sehrohrtiefe schießt. Größer als die normale Zielungenauigkeit, damit solche Treffer selten bleiben. Auf kurze Entfernung trifft der lange Rumpf trotzdem oft: Mit der Vorgabe von 20 Grad trifft etwa jeder zweite Schuss auf 120 Meter. 0 bedeutet präzises Zielen.");
    }

    @Change("012-remove-submarine-periscope-aim-error")
    void removePeriscopeAimError(DDL ddl) {
        ddl.sql("delete from game_config_parameters where id='SUBMARINE_BOT.PERISCOPE_AIM_ERROR_ANGLE'");
    }

    // Change 013 belonged to the periscope-depth torpedo (archived on archive/periscope-torpedo). It stays
    // unchanged because databases have already run it; change 014 removes its parameters again.
    @Change("013-seed-periscope-torpedo")
    void seedPeriscopeTorpedo(DDL ddl) {
        insertDefault(ddl, GameConfigParameterGroup.SUBMARINE_BOT, "PERISCOPE_AIM_ERROR_ANGLE", ANGLE, "0.3490658503988659",
                "Zielungenauigkeit gegen U-Boote auf Sehrohrtiefe",
                "Maximale absichtliche Zielabweichung, wenn ein U-Boot-Bot einen Torpedo auf Sehrohrtiefe gegen ein U-Boot auf Sehrohrtiefe schießt. Größer als die normale Zielungenauigkeit, damit solche Treffer selten bleiben. Auf kurze Entfernung trifft der lange Rumpf trotzdem oft: Mit der Vorgabe von 20 Grad trifft etwa jeder zweite Schuss auf 120 Meter. 0 bedeutet präzises Zielen.");
        insertDefault(ddl, GameConfigParameterGroup.SUBMARINE_BOT, "PERISCOPE_TORPEDO_CLIMB_ANGLE", ANGLE, "0.17453292519943295",
                "Steigwinkel des Torpedos auf Sehrohrtiefe (alle U-Boote)",
                "Gilt für Spieler und Bots: Ein mit Shift+Leertaste aus der Tiefe geschossener Torpedo steigt in diesem Winkel auf Sehrohrtiefe. Je flacher, desto mehr Abstand braucht man zum Ziel; liegt es zu nah, läuft der Torpedo noch steigend darunter durch.");
    }

    @Change("014-remove-periscope-torpedo")
    void removePeriscopeTorpedo(DDL ddl) {
        ddl.sql("delete from game_config_parameters where id in ('SUBMARINE_BOT.PERISCOPE_AIM_ERROR_ANGLE','SUBMARINE_BOT.PERISCOPE_TORPEDO_CLIMB_ANGLE')");
    }

    @Change("015-seed-magnetic-pistol")
    void seedMagneticPistol(DDL ddl) {
        insertDefault(ddl, GameConfigParameterGroup.SUBMARINE_BOT, "MAGNETIC_PISTOL_PROBABILITY", NUMBER, "1.0",
                "Zündwahrscheinlichkeit des Magnetzünders (alle Schützen)",
                "Gilt für Spieler und Bots: Läuft ein flacher Torpedo über ein U-Boot auf Sehrohrtiefe hinweg, löst der Magnetzünder mit dieser Wahrscheinlichkeit aus und versenkt es. Tief getauchte U-Boote bleiben sicher. 100 bedeutet, der Zünder versagt nie.");
    }

    @Change("016-seed-destroyer-bot-gunners")
    void seedDestroyerBotGunners(DDL ddl) {
        // Snapshot of the constants of BotDestroyerGunnery; distances in world units, angles in radians.
        var group = GameConfigParameterGroup.DESTROYER_BOT;
        insertDefault(ddl, group, "CANNON_RANGE", DISTANCE, "700", "Reichweite der Kanonen",
                "Bis zu dieser Entfernung in Welteinheiten nehmen die Bot-Kanonen eines Zerstörers sichtbare Schiffe unter Feuer.");
        insertDefault(ddl, group, "FLAK_RANGE", DISTANCE, "520", "Reichweite der Flak",
                "Bis zu dieser Entfernung in Welteinheiten schießt die Bot-Flak eines Zerstörers auf Flugzeuge.");
        insertDefault(ddl, group, "CANNON_SPREAD", ANGLE, "0.008", "Streuung der Kanonen",
                "Typische Abweichung eines Bot-Kanonenschusses in Radiant, seitlich; in der Höhe die Hälfte. Größer bedeutet weniger Treffer.");
        insertDefault(ddl, group, "FLAK_SPREAD", ANGLE, "0.025", "Streuung der Flak",
                "Typische Abweichung eines Bot-Flakschusses in Radiant, seitlich; in der Höhe die Hälfte.");
        insertDefault(ddl, group, "SALVO_INTERVAL", SECONDS, "4.0", "Pause zwischen den Salven",
                "So lange warten die Bot-Kanonen nach einer Salve mindestens, bevor sie die nächste abfeuern.");
        insertDefault(ddl, group, "SALVO_JITTER", SECONDS, "1.5", "Zusätzliche Salvenpause",
                "Zufälliger Anteil bis zu dieser Dauer, der zur Salvenpause hinzukommt, damit die Salven nicht im Takt fallen.");
        insertDefault(ddl, group, "TRAVERSE_FACTOR", NUMBER, "1.0", "Drehgeschwindigkeit der Geschütze",
                "Anteil der menschlichen Drehgeschwindigkeit beim Gedrückthalten der Richttaste, mit demselben Anlauf. 1 bedeutet so schnell wie ein Mensch; schneller ist nicht möglich.");
        insertDefault(ddl, group, "PERISCOPE_SIGHT_FACTOR", NUMBER, "0.7", "Sichtweite auf Sehrohre",
                "Anteil der Sehrohr-Sichtweite der Bots, ab der die Bot-Geschütze auf ein Sehrohr schießen. Kleiner gibt dem U-Boot mehr Chancen.");
    }

    @Change("017-seed-player-destroyer-bot-gunners")
    void seedPlayerDestroyerBotGunners(DDL ddl) {
        insertDefault(ddl, GameConfigParameterGroup.DESTROYER_BOT, "PLAYER_SHIP_SPREAD_FACTOR", NUMBER, "1.0",
                "Streuung der Bots auf Spielerzerstörern",
                "Auf dem Zerstörer eines Spielers bedienen Bots alle Geschütze, an denen kein Mensch steht. Ihre Streuung wird mit diesem Faktor multipliziert: 1 schießt wie die Bots des Bot-Zerstörers, 2 doppelt so ungenau. Ihre Treffer zählen für Schiff und Farbe, nicht für den Spieler persönlich.");
    }

    @Change("018-tighter-destroyer-bot-cannon")
    void tightenDestroyerBotCannon(DDL ddl) {
        // The bot cannons hit too rarely; a value changed in the admin is kept.
        ddl.sql("update game_config_parameters set parameter_value='0.006' where id='DESTROYER_BOT.CANNON_SPREAD' and parameter_value='0.008'");
    }

    @Change("019-seed-destroyer-torpedo-lookout")
    void seedDestroyerTorpedoLookout(DDL ddl) {
        var group = GameConfigParameterGroup.DESTROYER_BOT;
        insertDefault(ddl, group, "TORPEDO_SIGHT_RANGE", DISTANCE, "320", "Sichtweite auf Torpedos",
                "Bis zu dieser Entfernung bemerken die Ausguckposten eines Bot-Zerstörers eine Torpedolaufbahn, rundum. Läuft der Torpedo auf das Schiff zu, dreht der Zerstörer parallel zur Laufbahn und kehrt danach auf seinen Kurs zurück. Kleiner lässt Torpedos öfter treffen.");
        insertDefault(ddl, group, "TORPEDO_REACTION_TIME", SECONDS, "2.0", "Reaktionszeit auf Torpedos",
                "So lange vergeht zwischen dem Sichten eines Torpedos und dem Ruderlegen. Aus kurzer Entfernung abgefeuerte Torpedos treffen deshalb meist trotzdem.");
        insertDefault(ddl, group, "TORPEDO_EVADE_PROBABILITY", NUMBER, "0.75", "Ausweichwahrscheinlichkeit",
                "Anteil der gesichteten Torpedos, denen der Bot-Zerstörer ausweicht; die übrigen übersieht er. 100 bedeutet, er reagiert auf jeden gesichteten Torpedo.");
        insertDefault(ddl, group, "ESCORT_RANGE", DISTANCE, "700", "Geleitabstand",
                "Der Bot-Zerstörer sichert vor einem Frachter seiner Flotte, in langen Schlägen von Bug zu Bug. Kommt ein Gegner dem Frachter näher als dieser Abstand, greift er ihn an; danach kehrt er zum Frachter zurück. Größer lässt ihn weiter ausschwärmen und den Frachter öfter allein lassen.");
    }

    @Change("020-seed-destroyer-and-freighter-counts")
    void seedDestroyerAndFreighterCounts(DDL ddl) {
        var group = GameConfigParameterGroup.FLEET;
        for (String team : List.of("LIGHT", "DARK")) {
            String colour = team.equals("LIGHT") ? "Hell" : "Dunkel";
            insertDefault(ddl, group, team + "_DESTROYERS", NUMBER, "1", "Zerstörer " + colour,
                    "Bot-Zerstörer dieser Partei. Sie zählen zu den Torpedobooten; mindestens ein gewöhnliches Torpedoboot bleibt frei, damit ein Mensch es übernehmen kann.");
            insertDefault(ddl, group, team + "_FREIGHTERS", NUMBER, "3", "Frachter " + colour,
                    "Frachter dieser Partei auf den Schifffahrtswegen, zusätzlich zur Flotte. Gilt ab der nächsten Runde.");
        }
    }

    private void insertDefault(DDL ddl, String name, GameConfigParameterType type, String value,
                               String title, String description) {
        insertDefault(ddl, GameConfigParameterGroup.TORPEDO_BOAT_BOT, name, type, value, title, description);
    }

    private void insertDefault(DDL ddl, GameConfigParameterGroup parameterGroup, String name,
                               GameConfigParameterType type, String value, String title, String description) {
        String group = parameterGroup.name();
        String id = group + "." + name;
        ddl.sql("""
                insert into game_config_parameters
                    (id, parameter_group, parameter_type, name, title, description, parameter_value)
                select '%s', '%s', '%s', '%s', '%s', '%s', '%s'
                where not exists (select 1 from game_config_parameters where id = '%s')
                """.formatted(quote(id), quote(group), quote(type.name()), quote(name),
                quote(title), quote(description), quote(value), quote(id)));
    }

    private String quote(String value) {
        return value.replace("'", "''");
    }
    @Change("009-default-game-profile")
    void createDefaultProfile(DDL ddl) {
        var table = ddl.createTableIfNotExists("game_config_default_profile");
        table.addColumn("id").varchar(30).notNull().primaryKey();
        table.addColumn("profile_id").varchar(100).notNull();
    }

    @Change("010-tuned-game-config")
    void seedTunedGameConfig(DDL ddl) {
        // Bot strength and fleet values tuned on kuestenkrieg.de, read from the server on 2026-12-28.
        setValue(ddl, "FLEET.DARK_PLANES", "3");
        setValue(ddl, "FLEET.DARK_SUBMARINES", "3");
        setValue(ddl, "FLEET.DARK_TORPEDO_BOATS", "14");
        setValue(ddl, "FLEET.LIGHT_PLANES", "3");
        setValue(ddl, "FLEET.LIGHT_SUBMARINES", "3");
        setValue(ddl, "FLEET.LIGHT_TORPEDO_BOATS", "14");
        setValue(ddl, "SUBMARINE_BOT.AIM_ERROR_ANGLE", "0.05235987755982989");
        setValue(ddl, "SUBMARINE_BOT.AIM_MIN_CORRECTION_ANGLE", "0.0013962634015954637");
        setValue(ddl, "SUBMARINE_BOT.AIM_RESPONSE", "0.6");
        setValue(ddl, "SUBMARINE_BOT.AIM_TOLERANCE", "0.002617993877991494");
        setValue(ddl, "SUBMARINE_BOT.AIM_TURN_DAMPING", "0.45");
        setValue(ddl, "SUBMARINE_BOT.AIRCRAFT_MEMORY_SECONDS", "10.0");
        setValue(ddl, "SUBMARINE_BOT.APPROACH_SLOW_RANGE", "230.0");
        setValue(ddl, "SUBMARINE_BOT.ATTACK_MAX_RANGE", "400.0");
        setValue(ddl, "SUBMARINE_BOT.ATTACK_MIN_RANGE", "250.0");
        setValue(ddl, "SUBMARINE_BOT.CLOSE_FIRE_ARC", "1.2217304763960306");
        setValue(ddl, "SUBMARINE_BOT.CLOSE_FIRE_RANGE", "435.0");
        setValue(ddl, "SUBMARINE_BOT.CLOSE_MANEUVER_RANGE", "130.0");
        setValue(ddl, "SUBMARINE_BOT.DEEP_RANGE", "130.0");
        setValue(ddl, "SUBMARINE_BOT.DIVE_RANGE", "500.0");
        setValue(ddl, "SUBMARINE_BOT.FIRE_ARC", "0.24434609527920614");
        setValue(ddl, "SUBMARINE_BOT.FIRE_MAX_RANGE", "690.0");
        setValue(ddl, "SUBMARINE_BOT.FIRE_MIN_RANGE", "195.0");
        setValue(ddl, "SUBMARINE_BOT.HUMAN_TARGET_PRIORITY_CLEARANCE", "320.0");
        setValue(ddl, "SUBMARINE_BOT.RADAR_INTERCEPT_RANGE", "360.0");
        setValue(ddl, "SUBMARINE_BOT.RAM_RANGE", "102.0");
        setValue(ddl, "SUBMARINE_BOT.SAFE_RANGE", "220.0");
        setValue(ddl, "SUBMARINE_BOT.SHOT_ASCENT_RANGE", "180.0");
        setValue(ddl, "SUBMARINE_BOT.SURFACE_RANGE", "650.0");
        setValue(ddl, "SUBMARINE_BOT.TARGET_ALTERNATIVE_DISTANCE_FACTOR", "1.3");
        setValue(ddl, "SUBMARINE_BOT.TARGET_PREFERRED_ATTACKERS", "2");
        setValue(ddl, "SUBMARINE_BOT.TORPEDO_COOLDOWN_MIN", "15.0");
        setValue(ddl, "SUBMARINE_BOT.TORPEDO_COOLDOWN_VARIATION", "4.0");
        setValue(ddl, "SUBMARINE_BOT.UNDERWATER_CONTACT_RANGE", "849.555");
        setValue(ddl, "TORPEDO_BOAT_BOT.AIM_ERROR_ANGLE", "0.017453292519943295");
        setValue(ddl, "TORPEDO_BOAT_BOT.AIM_MIN_CORRECTION_ANGLE", "6.981317007977319E-4");
        setValue(ddl, "TORPEDO_BOAT_BOT.AIM_RESPONSE", "0.6");
        setValue(ddl, "TORPEDO_BOAT_BOT.AIM_TURN_DAMPING", "0.45");
        setValue(ddl, "TORPEDO_BOAT_BOT.APPROACH_SLOW_RANGE", "230.0");
        setValue(ddl, "TORPEDO_BOAT_BOT.CLOSE_FIRE_ARC", "1.2217304763960306");
        setValue(ddl, "TORPEDO_BOAT_BOT.CLOSE_FIRE_RANGE", "435.0");
        setValue(ddl, "TORPEDO_BOAT_BOT.CLOSE_MANEUVER_RANGE", "130.0");
        setValue(ddl, "TORPEDO_BOAT_BOT.FIRE_ARC", "0.24434609527920614");
        setValue(ddl, "TORPEDO_BOAT_BOT.FIRE_MAX_RANGE", "690.0");
        setValue(ddl, "TORPEDO_BOAT_BOT.FIRE_MIN_RANGE", "195.0");
        setValue(ddl, "TORPEDO_BOAT_BOT.HUMAN_TARGET_PRIORITY_CLEARANCE", "400.0");
        setValue(ddl, "TORPEDO_BOAT_BOT.RADAR_INTERCEPT_RANGE", "360.0");
        setValue(ddl, "TORPEDO_BOAT_BOT.RAM_RANGE", "102.0");
        setValue(ddl, "TORPEDO_BOAT_BOT.TARGET_ALTERNATIVE_DISTANCE_FACTOR", "1.5");
        setValue(ddl, "TORPEDO_BOAT_BOT.TARGET_PREFERRED_ATTACKERS", "1");
        setValue(ddl, "TORPEDO_BOAT_BOT.TORPEDO_COOLDOWN_MIN", "14.0");
        setValue(ddl, "TORPEDO_BOAT_BOT.TORPEDO_COOLDOWN_VARIATION", "4.0");
        ddl.sql("delete from game_config_default_profile");
        ddl.sql("delete from game_config_profiles");
        insertProfile(ddl, "56d848f5-22b6-442b-a49f-22c241440412", "burdown-standard-mittlerer-level", "dense-land", "BURN_DOWN", "burdown-standard-mittlerer-level",
                "{\"SUBMARINE_BOT.FIRE_ARC\":\"0.24434609527920614\",\"FLEET.DARK_TORPEDO_BOATS\":\"14\",\"TORPEDO_BOAT_BOT.CLOSE_FIRE_ARC\":\"1.2217304763960306\",\"SUBMARINE_BOT.AIM_ERROR_ANGLE\":\"0.0523598775598299\",\"FLEET.LIGHT_PLANES\":\"3\",\"TORPEDO_BOAT_BOT.AIM_ERROR_ANGLE\":\"0.017453292519943295\",\"SUBMARINE_BOT.SURFACE_RANGE\":\"650.0\",\"TORPEDO_BOAT_BOT.HUMAN_TARGET_PRIORITY_CLEARANCE\":\"400.0\",\"TORPEDO_BOAT_BOT.CLOSE_FIRE_RANGE\":\"435.0\",\"SUBMARINE_BOT.AIM_TURN_DAMPING\":\"0.45\",\"TORPEDO_BOAT_BOT.AIM_RESPONSE\":\"0.6\",\"SUBMARINE_BOT.AIM_MIN_CORRECTION_ANGLE\":\"0.0013962634015954637\",\"SUBMARINE_BOT.AIRCRAFT_MEMORY_SECONDS\":\"10.0\",\"TORPEDO_BOAT_BOT.TARGET_PREFERRED_ATTACKERS\":\"1\",\"SUBMARINE_BOT.HUMAN_TARGET_PRIORITY_CLEARANCE\":\"320.0\",\"SUBMARINE_BOT.DIVE_RANGE\":\"500.0\",\"SUBMARINE_BOT.DEEP_RANGE\":\"130.0\",\"TORPEDO_BOAT_BOT.TARGET_ALTERNATIVE_DISTANCE_FACTOR\":\"1.5\",\"SUBMARINE_BOT.TARGET_ALTERNATIVE_DISTANCE_FACTOR\":\"1.3\",\"FLEET.DARK_SUBMARINES\":\"3\",\"TORPEDO_BOAT_BOT.RADAR_INTERCEPT_RANGE\":\"360.0\",\"FLEET.LIGHT_TORPEDO_BOATS\":\"14\",\"TORPEDO_BOAT_BOT.TORPEDO_COOLDOWN_MIN\":\"14.0\",\"SUBMARINE_BOT.RAM_RANGE\":\"102.0\",\"SUBMARINE_BOT.TARGET_PREFERRED_ATTACKERS\":\"2\",\"SUBMARINE_BOT.ATTACK_MAX_RANGE\":\"400.0\",\"SUBMARINE_BOT.ATTACK_MIN_RANGE\":\"250.0\",\"SUBMARINE_BOT.AIM_TOLERANCE\":\"0.002617993877991494\",\"SUBMARINE_BOT.CLOSE_FIRE_RANGE\":\"435.0\",\"SUBMARINE_BOT.AIM_RESPONSE\":\"0.6\",\"SUBMARINE_BOT.SHOT_ASCENT_RANGE\":\"180.0\",\"TORPEDO_BOAT_BOT.RAM_RANGE\":\"102.0\",\"SUBMARINE_BOT.FIRE_MIN_RANGE\":\"195.0\",\"SUBMARINE_BOT.SAFE_RANGE\":\"220.0\",\"SUBMARINE_BOT.RADAR_INTERCEPT_RANGE\":\"360.0\",\"TORPEDO_BOAT_BOT.TORPEDO_COOLDOWN_VARIATION\":\"4.0\",\"TORPEDO_BOAT_BOT.FIRE_ARC\":\"0.24434609527920614\",\"SUBMARINE_BOT.FIRE_MAX_RANGE\":\"690.0\",\"FLEET.DARK_PLANES\":\"3\",\"TORPEDO_BOAT_BOT.CLOSE_MANEUVER_RANGE\":\"130.0\",\"SUBMARINE_BOT.APPROACH_SLOW_RANGE\":\"230.0\",\"TORPEDO_BOAT_BOT.APPROACH_SLOW_RANGE\":\"230.0\",\"SUBMARINE_BOT.TORPEDO_COOLDOWN_MIN\":\"15.0\",\"SUBMARINE_BOT.CLOSE_MANEUVER_RANGE\":\"130.0\",\"TORPEDO_BOAT_BOT.FIRE_MIN_RANGE\":\"195.0\",\"TORPEDO_BOAT_BOT.AIM_TURN_DAMPING\":\"0.45\",\"FLEET.LIGHT_SUBMARINES\":\"3\",\"TORPEDO_BOAT_BOT.FIRE_MAX_RANGE\":\"690.0\",\"TORPEDO_BOAT_BOT.AIM_MIN_CORRECTION_ANGLE\":\"6.981317007977319E-4\",\"SUBMARINE_BOT.UNDERWATER_CONTACT_RANGE\":\"849.555\",\"SUBMARINE_BOT.CLOSE_FIRE_ARC\":\"1.2217304763960306\",\"SUBMARINE_BOT.TORPEDO_COOLDOWN_VARIATION\":\"4.0\"}");
        insertProfile(ddl, "1b74994c-8049-4a62-8954-078d7a2df85d", "burndown-standard-mittlerer-level (Kopie)", "dense-land", "BURN_DOWN", "burndown-standard-mittlerer-level (kopie)",
                "{\"SUBMARINE_BOT.FIRE_ARC\":\"0.24434609527920614\",\"FLEET.DARK_TORPEDO_BOATS\":\"14\",\"TORPEDO_BOAT_BOT.CLOSE_FIRE_ARC\":\"1.2217304763960306\",\"SUBMARINE_BOT.AIM_ERROR_ANGLE\":\"0.0523598775598299\",\"FLEET.LIGHT_PLANES\":\"3\",\"TORPEDO_BOAT_BOT.AIM_ERROR_ANGLE\":\"0.017453292519943295\",\"SUBMARINE_BOT.SURFACE_RANGE\":\"650.0\",\"TORPEDO_BOAT_BOT.HUMAN_TARGET_PRIORITY_CLEARANCE\":\"400.0\",\"TORPEDO_BOAT_BOT.CLOSE_FIRE_RANGE\":\"435.0\",\"SUBMARINE_BOT.AIM_TURN_DAMPING\":\"0.45\",\"TORPEDO_BOAT_BOT.AIM_RESPONSE\":\"0.6\",\"SUBMARINE_BOT.AIM_MIN_CORRECTION_ANGLE\":\"0.0013962634015954637\",\"SUBMARINE_BOT.AIRCRAFT_MEMORY_SECONDS\":\"10.0\",\"TORPEDO_BOAT_BOT.TARGET_PREFERRED_ATTACKERS\":\"1\",\"SUBMARINE_BOT.HUMAN_TARGET_PRIORITY_CLEARANCE\":\"320.0\",\"SUBMARINE_BOT.DIVE_RANGE\":\"500.0\",\"SUBMARINE_BOT.DEEP_RANGE\":\"130.0\",\"TORPEDO_BOAT_BOT.TARGET_ALTERNATIVE_DISTANCE_FACTOR\":\"1.5\",\"SUBMARINE_BOT.TARGET_ALTERNATIVE_DISTANCE_FACTOR\":\"1.3\",\"FLEET.DARK_SUBMARINES\":\"3\",\"TORPEDO_BOAT_BOT.RADAR_INTERCEPT_RANGE\":\"360.0\",\"FLEET.LIGHT_TORPEDO_BOATS\":\"8\",\"TORPEDO_BOAT_BOT.TORPEDO_COOLDOWN_MIN\":\"14.0\",\"SUBMARINE_BOT.RAM_RANGE\":\"102.0\",\"SUBMARINE_BOT.TARGET_PREFERRED_ATTACKERS\":\"2\",\"SUBMARINE_BOT.ATTACK_MAX_RANGE\":\"400.0\",\"SUBMARINE_BOT.ATTACK_MIN_RANGE\":\"250.0\",\"SUBMARINE_BOT.AIM_TOLERANCE\":\"0.002617993877991494\",\"SUBMARINE_BOT.CLOSE_FIRE_RANGE\":\"435.0\",\"SUBMARINE_BOT.AIM_RESPONSE\":\"0.6\",\"SUBMARINE_BOT.SHOT_ASCENT_RANGE\":\"180.0\",\"TORPEDO_BOAT_BOT.RAM_RANGE\":\"102.0\",\"SUBMARINE_BOT.FIRE_MIN_RANGE\":\"195.0\",\"SUBMARINE_BOT.SAFE_RANGE\":\"220.0\",\"SUBMARINE_BOT.RADAR_INTERCEPT_RANGE\":\"360.0\",\"TORPEDO_BOAT_BOT.TORPEDO_COOLDOWN_VARIATION\":\"4.0\",\"TORPEDO_BOAT_BOT.FIRE_ARC\":\"0.24434609527920614\",\"SUBMARINE_BOT.FIRE_MAX_RANGE\":\"690.0\",\"FLEET.DARK_PLANES\":\"5\",\"TORPEDO_BOAT_BOT.CLOSE_MANEUVER_RANGE\":\"130.0\",\"SUBMARINE_BOT.APPROACH_SLOW_RANGE\":\"230.0\",\"TORPEDO_BOAT_BOT.APPROACH_SLOW_RANGE\":\"230.0\",\"SUBMARINE_BOT.TORPEDO_COOLDOWN_MIN\":\"15.0\",\"SUBMARINE_BOT.CLOSE_MANEUVER_RANGE\":\"130.0\",\"TORPEDO_BOAT_BOT.FIRE_MIN_RANGE\":\"195.0\",\"TORPEDO_BOAT_BOT.AIM_TURN_DAMPING\":\"0.45\",\"FLEET.LIGHT_SUBMARINES\":\"3\",\"TORPEDO_BOAT_BOT.FIRE_MAX_RANGE\":\"690.0\",\"TORPEDO_BOAT_BOT.AIM_MIN_CORRECTION_ANGLE\":\"6.981317007977319E-4\",\"SUBMARINE_BOT.UNDERWATER_CONTACT_RANGE\":\"849.555\",\"SUBMARINE_BOT.CLOSE_FIRE_ARC\":\"1.2217304763960306\",\"SUBMARINE_BOT.TORPEDO_COOLDOWN_VARIATION\":\"4.0\"}");
        insertProfile(ddl, "b539d394-a45a-44d8-b29f-f9fe82a9a054", "endlos-standard-mittlerer-level", "dense-land", "ENDLESS", "endlos-standard-mittlerer-level",
                "{\"SUBMARINE_BOT.FIRE_ARC\":\"0.24434609527920614\",\"FLEET.DARK_TORPEDO_BOATS\":\"14\",\"TORPEDO_BOAT_BOT.CLOSE_FIRE_ARC\":\"1.2217304763960306\",\"SUBMARINE_BOT.AIM_ERROR_ANGLE\":\"0.05235987755982989\",\"FLEET.LIGHT_PLANES\":\"3\",\"TORPEDO_BOAT_BOT.AIM_ERROR_ANGLE\":\"0.017453292519943295\",\"SUBMARINE_BOT.SURFACE_RANGE\":\"650.0\",\"TORPEDO_BOAT_BOT.HUMAN_TARGET_PRIORITY_CLEARANCE\":\"400.0\",\"TORPEDO_BOAT_BOT.CLOSE_FIRE_RANGE\":\"435.0\",\"SUBMARINE_BOT.AIM_TURN_DAMPING\":\"0.45\",\"TORPEDO_BOAT_BOT.AIM_RESPONSE\":\"0.6\",\"SUBMARINE_BOT.AIM_MIN_CORRECTION_ANGLE\":\"0.0013962634015954637\",\"SUBMARINE_BOT.AIRCRAFT_MEMORY_SECONDS\":\"10.0\",\"TORPEDO_BOAT_BOT.TARGET_PREFERRED_ATTACKERS\":\"1\",\"SUBMARINE_BOT.HUMAN_TARGET_PRIORITY_CLEARANCE\":\"320.0\",\"SUBMARINE_BOT.DIVE_RANGE\":\"500.0\",\"SUBMARINE_BOT.DEEP_RANGE\":\"130.0\",\"TORPEDO_BOAT_BOT.TARGET_ALTERNATIVE_DISTANCE_FACTOR\":\"1.5\",\"SUBMARINE_BOT.TARGET_ALTERNATIVE_DISTANCE_FACTOR\":\"1.3\",\"FLEET.DARK_SUBMARINES\":\"3\",\"TORPEDO_BOAT_BOT.RADAR_INTERCEPT_RANGE\":\"360.0\",\"FLEET.LIGHT_TORPEDO_BOATS\":\"14\",\"TORPEDO_BOAT_BOT.TORPEDO_COOLDOWN_MIN\":\"14.0\",\"SUBMARINE_BOT.RAM_RANGE\":\"102.0\",\"SUBMARINE_BOT.TARGET_PREFERRED_ATTACKERS\":\"2\",\"SUBMARINE_BOT.ATTACK_MAX_RANGE\":\"400.0\",\"SUBMARINE_BOT.ATTACK_MIN_RANGE\":\"250.0\",\"SUBMARINE_BOT.AIM_TOLERANCE\":\"0.002617993877991494\",\"SUBMARINE_BOT.CLOSE_FIRE_RANGE\":\"435.0\",\"SUBMARINE_BOT.AIM_RESPONSE\":\"0.6\",\"SUBMARINE_BOT.SHOT_ASCENT_RANGE\":\"180.0\",\"TORPEDO_BOAT_BOT.RAM_RANGE\":\"102.0\",\"SUBMARINE_BOT.FIRE_MIN_RANGE\":\"195.0\",\"SUBMARINE_BOT.SAFE_RANGE\":\"220.0\",\"SUBMARINE_BOT.RADAR_INTERCEPT_RANGE\":\"360.0\",\"TORPEDO_BOAT_BOT.TORPEDO_COOLDOWN_VARIATION\":\"4.0\",\"TORPEDO_BOAT_BOT.FIRE_ARC\":\"0.24434609527920614\",\"SUBMARINE_BOT.FIRE_MAX_RANGE\":\"690.0\",\"FLEET.DARK_PLANES\":\"3\",\"TORPEDO_BOAT_BOT.CLOSE_MANEUVER_RANGE\":\"130.0\",\"SUBMARINE_BOT.APPROACH_SLOW_RANGE\":\"230.0\",\"TORPEDO_BOAT_BOT.APPROACH_SLOW_RANGE\":\"230.0\",\"SUBMARINE_BOT.TORPEDO_COOLDOWN_MIN\":\"15.0\",\"SUBMARINE_BOT.CLOSE_MANEUVER_RANGE\":\"130.0\",\"TORPEDO_BOAT_BOT.FIRE_MIN_RANGE\":\"195.0\",\"TORPEDO_BOAT_BOT.AIM_TURN_DAMPING\":\"0.45\",\"FLEET.LIGHT_SUBMARINES\":\"3\",\"TORPEDO_BOAT_BOT.FIRE_MAX_RANGE\":\"690.0\",\"TORPEDO_BOAT_BOT.AIM_MIN_CORRECTION_ANGLE\":\"6.981317007977319E-4\",\"SUBMARINE_BOT.UNDERWATER_CONTACT_RANGE\":\"849.555\",\"SUBMARINE_BOT.CLOSE_FIRE_ARC\":\"1.2217304763960306\",\"SUBMARINE_BOT.TORPEDO_COOLDOWN_VARIATION\":\"4.0\"}");
        ddl.sql("insert into game_config_default_profile (id, profile_id) values ('default', 'b539d394-a45a-44d8-b29f-f9fe82a9a054')");
    }

    private void setValue(DDL ddl, String id, String value) {
        ddl.sql("update game_config_parameters set parameter_value='%s' where id='%s'".formatted(quote(value), quote(id)));
    }

    private void insertProfile(DDL ddl, String id, String name, String setupId, String gameMode, String nameKey, String parameterValues) {
        ddl.sql("insert into game_config_profiles (id, name, parameter_values, setup_id, game_mode, name_key) values ('%s', '%s', '%s', '%s', '%s', '%s')"
                .formatted(quote(id), quote(name), quote(parameterValues), quote(setupId), quote(gameMode), quote(nameKey)));
    }
}
