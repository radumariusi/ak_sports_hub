package ro.ak.sportshub.core.sports

import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import ro.ak.sportshub.core.model.Quality
import ro.ak.sportshub.core.model.SourcePreferences

/**
 * Teste pentru precizia noului algoritm de identificare, filtrare și ordonare a surselor:
 * - scenariu realist la scară mare (30.000 canale, 11 PPV reale vs 80+ capcane false);
 * - ierarhia strictă Certitudine > Rezoluție/Limbă;
 * - motorul EventChannels (fus din prefix, separatori, taguri calitate, UFC, date expirate);
 * - excludere negativă agresivă prin EPG (alt meci în aceeași competiție, non-meci vs generic);
 * - separare rețea generică vs canal exact, OTT, sport pe canal, coliziuni de echipe.
 */
class SourcePrecisionTest {

    private val bucharest = ZoneId.of("Europe/Bucharest")
    private val london = ZoneId.of("Europe/London")
    private val newYork = ZoneId.of("America/New_York")

    // Sâmbătă 14.11.2026, 19:45 UTC (19:45 Londra, 21:45 București, 14:45 New York)
    private val kickoff = ZonedDateTime.of(2026, 11, 14, 19, 45, 0, 0, london).toInstant().toEpochMilli()
    private val now = ZonedDateTime.of(2026, 11, 14, 18, 0, 0, 0, bucharest).toInstant().toEpochMilli()

    @Test
    fun `scenariu 30000 canale - 11 PPV reale vs 80+ capcane false`() {
        val groupKeys = ArrayList<String>(30_100)
        val groups = HashMap<String, Set<String>>()
        val epgBusy = HashMap<String, List<BusyChannels.Slot>>()
        val airingMap = HashMap<String, List<AiringCheck.Airing>>()

        // 1. 29.850 canale de umplutură (filme, generaliste, știri, țări diverse)
        for (i in 1..29_850) {
            val gk = "xx:channel $i"
            groupKeys += gk
        }

        // 2. Capcane false (~85+):
        // - 12 canale goale Peacock și 12 canale goale DAZN PPV
        val emptyEventKeys = HashSet<String>()
        for (i in 1..12) {
            val pk = "us:peacock $i"
            groupKeys += pk
            groups[pk] = setOf("USA | PEACOCK PPV")
            emptyEventKeys += pk

            val dk = "uk:dazn ppv $i"
            groupKeys += dk
            groups[dk] = setOf("UK: DAZN EVENTS")
            emptyEventKeys += dk
        }
        // - Canale de alt sport / știri / club TV
        val wrongSportKeys = listOf(
            "uk:sky sport f1", "uk:sky sport golf", "uk:sky sport news", "uk:sky sport cricket",
            "uk:mutv", "uk:lfc tv", "es:real madrid tv", "us:nfl network", "us:nba tv",
        )
        groupKeys += wrongSportKeys

        // - Canale din PresetRights și posturi anunțate cu EPG care arată ALTCEVA la ora meciului
        val mismatchedStations = listOf(
            "uk:sky sport main event" to "Snooker: UK Championship",
            "uk:tnt sport 2" to "MotoGP Sprint Replay",
            "ro:digi sport 2" to "LaLiga: Betis vs Sevilla",
            "ro:digi sport 3" to "Premier League Review",
            "ro:prima sport 1" to "Știri sportive",
            "de:dazn 2" to "Bundesliga Highlights",
            "es:m laliga" to "LaLiga: Valencia vs Getafe",
            "it:sky sport calcio" to "Serie A Magazine",
        )
        for ((gk, show) in mismatchedStations) {
            groupKeys += gk
            airingMap[gk] = listOf(AiringCheck.Airing(kickoff - 600_000, kickoff + 7_200_000, show, show))
        }
        // - Un canal ocupat cu alt meci cunoscut în BusyChannels
        groupKeys += "uk:tnt sport 3"
        epgBusy["uk:tnt sport 3"] = listOf(BusyChannels.Slot(kickoff - 600_000, kickoff + 7_200_000, "other-match"))

        // - Rețele generice („DAZN” → „dazn 1”, „beIN Sports” → „bein sport 1”)
        groupKeys += "es:dazn 1"
        groupKeys += "fr:bein sport 1"

        // 3. Cele 11 canale PPV / Event REALE pentru Arsenal vs Chelsea (19:45 Londra / 21:45 București):
        val realPpvRaw = listOf(
            101L to ("uk:ppv 01 arsenal vs chelsea" to ("UK: PPV 01 | Arsenal vs Chelsea 19:45" to "UK | PPV EVENTS")),
            102L to ("uk:ppv 02 arsenal v chelsea" to ("UK: PPV 02: Arsenal v Chelsea 19:45 FHD" to "UK | PPV EVENTS")),
            103L to ("uk:efl 03 arsenal chelsea" to ("UK: EFL 03 - Arsenal - Chelsea 19:45" to "UK | EFL PPV")),
            104L to ("uk:sky sports+ 04 arsenal chelsea" to ("UK: Sky Sports+ 04 | Arsenal vs Chelsea 19:45 4K" to "UK | SKY SPORTS+")),
            105L to ("us:peacock 13 arsenal chelsea" to ("US: Peacock 13: Chelsea @ Arsenal 2:45 PM ET" to "USA | PEACOCK PPV")),
            106L to ("ro:event 01 arsenal chelsea" to ("RO: EVENT 01 | Arsenal vs Chelsea 21:45" to "RO | EVENIMENTE")),
            107L to ("uk:hub premier 01 arsenal chelsea" to ("UK: Hub Premier 01: Arsenal vs Chelsea 19:45" to "HUB PREMIER")),
            108L to ("uk:box office 01 arsenal chelsea" to ("Box Office 01: Arsenal vs Chelsea 19:45 UK" to "PPV")),
            109L to ("de:dazn event 01 arsenal chelsea" to ("DE: DAZN Event 01: Arsenal x Chelsea 20:45" to "DE | DAZN PPV")),
            110L to ("uk:viaplay 01 arsenal chelsea" to ("UK: Viaplay 01 | Arsenal vs Chelsea" to "UK | VIAPLAY")),
            111L to ("uk:supersport 01 arsenal chelsea" to ("SuperSport 01: Arsenal / Chelsea 19:45 UK" to "SUPERSPORT PPV")),
        )
        // + Capcane PPV false: meci vechi datat, echipe U21, alt meci
        val fakePpvRaw = listOf(
            201L to ("uk:ppv 91 arsenal chelsea old" to ("UK: PPV 91 | 10/11 Arsenal vs Chelsea 19:45" to "UK | PPV EVENTS")),
            202L to ("uk:ppv 92 arsenal u21 chelsea u21" to ("UK: PPV 92 | Arsenal U21 vs Chelsea U21 19:45" to "UK | PPV EVENTS")),
            203L to ("uk:ppv 93 liverpool vs city" to ("UK: PPV 93 | Liverpool vs Man City 19:45" to "UK | PPV EVENTS")),
        )
        realPpvRaw.forEach { groupKeys += it.second.first }
        fakePpvRaw.forEach { groupKeys += it.second.first }

        // + 1 canal exact EPG și 1 canal exact anunțat fără contradicție EPG
        groupKeys += "uk:tnt sport 1"
        groupKeys += "uk:sky sport premier league"
        airingMap["uk:sky sport premier league"] = listOf(AiringCheck.Airing(kickoff - 600_000, kickoff + 7_200_000, "Live Football", "Live Football"))

        val t0 = System.nanoTime()
        val index = StationIndex(groupKeys, groups)

        val match = Match(
            id = "espn:EPL-1",
            sport = Sport.FOOTBALL,
            competition = "English Premier League",
            home = "Arsenal",
            away = "Chelsea",
            start = kickoff,
            end = kickoff + 7_200_000,
            status = MatchStatus.SCHEDULED,
            stations = listOf(
                TvStation("Sky Sports Premier League", "United Kingdom"),
                TvStation("Sky Sports Main Event", "United Kingdom"),
                TvStation("TNT Sports 2", "United Kingdom"),
                TvStation("DAZN", "Spain"), // generic -> STATION_GENERIC
                TvStation("beIN Sports", "France"), // generic -> STATION_GENERIC
                TvStation("Peacock", "USA"), // streaming -> excluse cele 12 goale
                TvStation("Sky Sports+ app", "United Kingdom"), // OTT-only
            ),
            providers = setOf(Espn.PROVIDER, LiveSoccerTv.PROVIDER),
        )

        val slots = (realPpvRaw + fakePpvRaw).map { (id, info) ->
            val (_, pair) = info
            EventChannels.parse(id, pair.first, pair.second, now, bucharest, usePrefixZone = true)
        }.filter { it.home != null && (it.start == null || it.start in (now - 12 * 3_600_000L)..(now + 48 * 3_600_000L)) }

        val slotKeyById = (realPpvRaw + fakePpvRaw).associate { (id, info) -> id to info.first }
        val assembled = MatchAssembler.assemble(
            events = listOf(
                SportEvent(Espn.PROVIDER, "EPL-1", "Soccer", "English Premier League", "Arsenal", "Chelsea", kickoff, stations = match.stations),
            ),
            broadcasts = emptyList(),
            now = now,
            slots = slots,
        ).single { it.home == "Arsenal" && it.away == "Chelsea" }

        val eventKeys = assembled.eventChannels.mapNotNull { slotKeyById[it] }.toSet()
        val allSlotKeys = slots.mapNotNull { slotKeyById[it.channelId] }.toSet()

        val finder = SourceFinder(index, SportsKnowledge(presetRights = true))
        val rawFound = finder.find(
            match = assembled,
            epgKeys = listOf("uk:tnt sport 1"),
            eventKeys = eventKeys,
            otherEventKeys = allSlotKeys - eventKeys,
            emptyEventKeys = emptyEventKeys,
        )
        val afterBusy = BusyChannels.adjust(assembled, rawFound, epgBusy)
        val finalFound = AiringCheck.adjust(assembled, afterBusy) { airingMap[it] }
        val elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - t0)

        val matchSources = finalFound.map { f ->
            MatchSource(f.groupKey, f.groupKey, "en", Quality.FHD, f.confidence, f.station, f.rejected, f.origin, f.airing)
        }
        val ordered = MatchSources.order(matchSources, isFavorite = false, prefs = SourcePreferences())
        val part = MatchSources.partition(ordered)
        val summary = MatchSources.summary(matchSources)

        // Verificăm că toate cele 11 PPV-uri reale au intrat ca EVENT (sigur)
        val foundEventKeys = part.sureAndExact.filter { it.members.first().confidence == Confidence.EVENT }.map { it.key }.toSet()
        assertEquals(realPpvRaw.map { it.second.first }.toSet(), foundEventKeys)

        // Verificăm că capcanele NU sunt în sursele sigure/anunțate
        val activeKeys = part.sureAndExact.map { it.key }.toSet()
        assertTrue("uk:tnt sport 1" in activeKeys) // EPG
        assertTrue("uk:sky sport premier league" in activeKeys) // STATION exact cu generic EPG ("Live Football")
        assertEquals(13, activeKeys.size) // exact 11 PPV + 1 EPG + 1 STATION exact
        assertEquals(13, summary.count)
        assertEquals(13, summary.sure)

        // Nicio capcană falsă în activeKeys:
        assertFalse("uk:sky sport main event" in activeKeys) // Snooker
        assertFalse("uk:tnt sport 2" in activeKeys) // MotoGP
        assertFalse("uk:tnt sport 3" in activeKeys) // alt meci în BusyChannels
        assertFalse("ro:digi sport 2" in activeKeys) // alt meci din LaLiga
        assertFalse("ro:digi sport 3" in activeKeys) // Premier League Review
        assertFalse("ro:prima sport 1" in activeKeys) // Știri
        assertFalse("es:dazn 1" in activeKeys) // generic network
        assertFalse("fr:bein sport 1" in activeKeys) // generic network
        assertFalse(activeKeys.any { it in emptyEventKeys }) // 24 canale goale Peacock/DAZN PPV
        assertFalse(activeKeys.any { it in wrongSportKeys }) // F1 / Golf / News / MUTV
        assertFalse("uk:ppv 91 arsenal chelsea old" in activeKeys) // dată veche
        assertFalse("uk:ppv 92 arsenal u21 chelsea u21" in activeKeys) // U21
        assertFalse("uk:ppv 93 liverpool vs city" in activeKeys) // alt meci

        // Performanță pe 30.000 canale: mult sub 2s pe JVM
        assertTrue("Prea lent pe 30k canale: ${elapsedMs}ms", elapsedMs < 2_000L)
    }

    @Test
    fun `ierarhie stricta - certitudinea bate rezolutia 4K si limba`() {
        val sources = listOf(
            MatchSource("rights4k", "ro:digi 4k", "ro", Quality.UHD, Confidence.RIGHTS),
            MatchSource("generic4k", "es:dazn 4k", "es", Quality.UHD, Confidence.STATION_GENERIC),
            MatchSource("station4k", "uk:sky 4k", "en", Quality.UHD, Confidence.STATION),
            MatchSource("ppvhd", "uk:ppv hd", "en", Quality.HD, Confidence.EVENT),
            MatchSource("epgsd", "ro:epg sd", "ro", Quality.SD, Confidence.EPG),
            MatchSource("manual", "xx:manual", null, Quality.SD, Confidence.CONFIRMED),
        )
        val ordered = MatchSources.order(sources, isFavorite = true, prefs = SourcePreferences(preferredLanguages = listOf("en", "ro")))
        assertEquals(
            listOf("xx:manual", "uk:ppv hd", "ro:epg sd", "uk:sky 4k", "ro:digi 4k", "es:dazn 4k"),
            ordered.map { it.key },
        )
        val summary = MatchSources.summary(sources)
        assertEquals(4, summary.count) // doar CONFIRMED, EVENT, EPG, STATION
        assertEquals(4, summary.sure)
    }

    @Test
    fun `EventChannels - curata calitatea, deduce fusul din prefix si leaga galele UFC`() {
        val ufcTime = ZonedDateTime.of(2026, 11, 15, 3, 0, 0, 0, ZoneId.of("UTC")).toInstant().toEpochMilli()
        val ufcSlot = EventChannels.parse(1, "US: PPV 2 | Gane vs Hokit 10:00 PM FHD 50FPS", "UFC PPV", now, bucharest, usePrefixZone = true)
        assertEquals("Gane", ufcSlot.home)
        assertEquals("Hokit", ufcSlot.away)
        assertEquals(ufcTime, ufcSlot.start)

        val espnUfc = SportEvent(Espn.PROVIDER, "UFC-9", "Fighting", "UFC", "UFC 334: Gane vs. Hokit", "", ufcTime)
        val matches = MatchAssembler.assemble(listOf(espnUfc), emptyList(), now, slots = listOf(ufcSlot))
        assertEquals(1, matches.size)
        assertEquals(listOf(1L), matches.single().eventChannels)
    }

    @Test
    fun `AiringCheck elimina alt meci din aceeasi competitie si pastreaza sloturile generice`() {
        val m = Match("m", Sport.FOOTBALL, "Spanish LaLiga", "Real Madrid", "Barcelona", kickoff, kickoff + 7_200_000, MatchStatus.SCHEDULED)
        val found = listOf(
            FoundSource("es:dazn 1", Confidence.STATION, "DAZN 1"),
            FoundSource("es:m laliga", Confidence.STATION, "M+ LaLiga"),
            FoundSource("ro:digi 1", Confidence.STATION, "Digi Sport 1"),
            FoundSource("ro:digi 2", Confidence.STATION, "Digi Sport 2"),
        )
        val airing = mapOf(
            // Alt meci din EXACT aceeași competiție (LaLiga)! Trebuie exclus!
            "es:dazn 1" to listOf(AiringCheck.Airing(kickoff - 600_000, kickoff + 7_200_000, "LaLiga: Betis vs Sevilla", "LaLiga: Betis vs Sevilla")),
            // Titlu generic al competiției fără echipe străine → păstrat!
            "es:m laliga" to listOf(AiringCheck.Airing(kickoff - 600_000, kickoff + 7_200_000, "LaLiga Live", "LaLiga Live")),
            // Altă emisiune non-meci cu cuvântul competiției → exclus!
            "ro:digi 1" to listOf(AiringCheck.Airing(kickoff - 600_000, kickoff + 7_200_000, "LaLiga Highlights", "LaLiga Highlights")),
            // Meciul nostru → păstrat!
            "ro:digi 2" to listOf(AiringCheck.Airing(kickoff - 600_000, kickoff + 7_200_000, "Real Madrid - FC Barcelona", "Real Madrid - FC Barcelona")),
        )
        val out = AiringCheck.adjust(m, found) { airing[it] }.map { it.groupKey }
        assertEquals(listOf("es:m laliga", "ro:digi 2"), out)
    }

    @Test
    fun `StationNames, LiveOnSat, OTT, TeamNames si couldBe`() {
        // LiveOnSat: „Sport TV6 Portugal HD” extrage țara „portugal”
        val (cleanName, country) = StationNames.splitCountry("Sport TV6 Portugal HD")
        assertEquals("sport tv6", cleanName)
        assertEquals("portugal", country)

        val losHtml = """
            <html><body>
            <div>Saturday, 14th November</div>
            <div>LaLiga</div>
            <div>Real Madrid v Barcelona</div>
            <div>ST: 20:00</div>
            <table><tr><td><a href="#">Sport TV6 Portugal HD</a></td></tr></table>
            </body></html>
        """.trimIndent()
        val losEvent = LiveOnSat.parse(losHtml, LocalDate.of(2026, 11, 14)).single()
        assertEquals("portugal", losEvent.stations.single().country)

        // Rețea generică vs exact
        val idx = StationIndex(listOf("es:dazn 1", "es:dazn 2", "uk:sky sport f1", "uk:sky sport news", "uk:mutv"))
        assertTrue(idx.find(TvStation("DAZN", "Spain")).isEmpty())
        assertEquals(listOf("es:dazn 1"), idx.findGeneric(TvStation("DAZN", "Spain")))

        // OTT-only
        assertTrue(StreamingServices.isOttOnly("Sky Sports+ app"))
        assertTrue(StreamingServices.isOttOnly("DAZN (Watch it live)"))
        assertTrue(StreamingServices.isOttOnly("Digi Online"))
        assertFalse(StreamingServices.isOttOnly("Digi Sport 1"))
        assertFalse(StreamingServices.isOttOnly("TNT Sports 1"))

        // Filtrare sport / știri / club TV
        assertTrue(idx.isIncompatible("uk:sky sport f1", Sport.FOOTBALL))
        assertTrue(idx.isIncompatible("uk:sky sport news", Sport.FOOTBALL))
        assertTrue(idx.isIncompatible("uk:mutv", Sport.FOOTBALL, isFriendly = false))
        assertFalse(idx.isIncompatible("uk:mutv", Sport.FOOTBALL, isFriendly = true))
        assertFalse(idx.isIncompatible("uk:sky sport f1", Sport.MOTORSPORT))

        // Paris FC ≠ Paris Saint-Germain; San Antonio ≠ San Diego
        assertFalse(TeamNames.same("Paris FC", "Paris Saint-Germain"))
        assertTrue(TeamNames.same("PSG", "Paris Saint-Germain"))
        assertFalse(MatchAssembler.couldBe("San Diego", "San Antonio Spurs"))
        assertTrue(MatchAssembler.couldBe("Arm.", "Armenia"))
    }
}
