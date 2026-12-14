package ro.ak.sportshub.core.sports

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

class BroadcastGroupingTest {

    private val bucharest = ZoneId.of("Europe/Bucharest")
    private val london = ZoneId.of("Europe/London")

    // Sâmbătă 14.11.2026, 21:45 București (19:45 Londra / UTC)
    private val startMs = ZonedDateTime.of(2026, 11, 14, 21, 45, 0, 0, bucharest).toInstant().toEpochMilli()
    private val endMs = startMs + TimeUnit.HOURS.toMillis(2) // 23:45 București

    @Test
    fun `BroadcastWindow formatText formateaza strict De la HH mm (HH mm–HH mm)`() {
        val window = BroadcastWindow(startMs, endMs)
        assertEquals("De la 21:45 (21:45–23:45)", window.formatText(bucharest))
        assertEquals("De la 19:45 (19:45–21:45)", window.formatText(london))
    }

    @Test
    fun `BroadcastWindow forMatch foloseste endMs cand e valid sau durata tipica a sportului`() {
        val w1 = BroadcastWindow.forMatch(startMs, endMs, Sport.FOOTBALL)
        assertEquals(startMs, w1.startMs)
        assertEquals(endMs, w1.endMs)

        // Fallback când endMs <= startMs
        val w2 = BroadcastWindow.forMatch(startMs, 0, Sport.FOOTBALL)
        assertEquals(startMs, w2.startMs)
        assertEquals(startMs + TimeUnit.MINUTES.toMillis(120), w2.endMs)

        val w3 = BroadcastWindow.forMatch(startMs, 0, null)
        assertEquals(startMs, w3.startMs)
        assertEquals(startMs + Sport.DEFAULT_DURATION_MS, w3.endMs)
    }

    @Test
    fun `BroadcastStationGroup headerText respecta strict formatul cerut`() {
        val window = BroadcastWindow(startMs, endMs)

        // 3 variante cu țară
        val group3 = BroadcastStationGroup(
            stationName = "Digi Sport 1",
            country = "RO",
            variants = listOf(
                MatchSource("s1", "ro:digi sport 1", "ro", Quality.UHD, Confidence.STATION),
                MatchSource("s2", "ro:digi sport 1", "ro", Quality.FHD, Confidence.STATION),
                MatchSource("s3", "ro:digi sport 1", "ro", Quality.HD, Confidence.STATION),
            ),
            broadcastWindow = window,
            confidence = Confidence.STATION,
        )
        assertEquals("3 variante", group3.variantCountText)
        assertEquals("Digi Sport 1 [RO] · 3 variante · De la 21:45 (21:45–23:45)", group3.headerText(bucharest))

        // 1 variantă cu țară
        val group1 = BroadcastStationGroup(
            stationName = "Sky Sports Premier League",
            country = "UK",
            variants = listOf(
                MatchSource("s1", "uk:sky sport premier league", "en", Quality.FHD, Confidence.EPG),
            ),
            broadcastWindow = window,
            confidence = Confidence.EPG,
        )
        assertEquals("1 variantă", group1.variantCountText)
        assertEquals("Sky Sports Premier League [UK] · 1 variantă · De la 19:45 (19:45–21:45)", group1.headerText(london))

        // Fără țară
        val groupNoCountry = BroadcastStationGroup(
            stationName = "Arena Sport 1",
            country = null,
            variants = listOf(
                MatchSource("s1", "arena sport 1", "sr", Quality.HD, Confidence.STATION),
            ),
            broadcastWindow = window,
            confidence = Confidence.STATION,
        )
        assertEquals("1 variantă", groupNoCountry.variantCountText)
        assertEquals("Arena Sport 1 · 1 variantă · De la 21:45 (21:45–23:45)", groupNoCountry.headerText(bucharest))
    }

    @Test
    fun `resolveCountry respecta ierarhia stricta stationCountry, channelCountry, groupName, competition`() {
        // 1. Post anunțat
        assertEquals("RO", BroadcastGrouping.resolveCountry("Romania", "UK", "ES | SPORTS", "Premier League"))
        assertEquals("UK", BroadcastGrouping.resolveCountry("United Kingdom", null, null, null))
        assertEquals("ES", BroadcastGrouping.resolveCountry("Spain", null, null, null))
        assertEquals("US", BroadcastGrouping.resolveCountry("USA", null, null, null))
        assertEquals("DE", BroadcastGrouping.resolveCountry("Germany", null, null, null))

        // 2. Țara canalului
        assertEquals("RO", BroadcastGrouping.resolveCountry(null, "ro", "UK | SPORTS", "Premier League"))
        assertEquals("UK", BroadcastGrouping.resolveCountry(null, "UK", null, null))
        assertEquals("IT", BroadcastGrouping.resolveCountry(null, "it", null, null))

        // 3. Prefix grup din playlist
        assertEquals("UK", BroadcastGrouping.resolveCountry(null, null, "UK | SPORTS", "SuperLiga"))
        assertEquals("RO", BroadcastGrouping.resolveCountry(null, null, "RO: Sport", "Premier League"))
        assertEquals("ES", BroadcastGrouping.resolveCountry(null, null, "|ES| Deportes", null))
        assertEquals("FR", BroadcastGrouping.resolveCountry(null, null, "[FR] Sports", null))
        assertEquals("US", BroadcastGrouping.resolveCountry(null, null, "USA | PEACOCK PPV", null))

        // 4. Fallback competiție
        assertEquals("RO", BroadcastGrouping.resolveCountry(null, null, null, "SuperLiga"))
        assertEquals("RO", BroadcastGrouping.resolveCountry(null, null, null, "Liga 1"))
        assertEquals("RO", BroadcastGrouping.resolveCountry(null, null, null, "Cupa Romaniei"))
        assertEquals("UK", BroadcastGrouping.resolveCountry(null, null, null, "Premier League"))
        assertEquals("UK", BroadcastGrouping.resolveCountry(null, null, null, "FA Cup"))
        assertEquals("ES", BroadcastGrouping.resolveCountry(null, null, null, "LaLiga"))
        assertEquals("ES", BroadcastGrouping.resolveCountry(null, null, null, "Copa del Rey"))
        assertEquals("IT", BroadcastGrouping.resolveCountry(null, null, null, "Serie A"))
        assertEquals("DE", BroadcastGrouping.resolveCountry(null, null, null, "Bundesliga"))
        assertEquals("FR", BroadcastGrouping.resolveCountry(null, null, null, "Ligue 1"))
        assertEquals("NL", BroadcastGrouping.resolveCountry(null, null, null, "Eredivisie"))
        assertEquals("PT", BroadcastGrouping.resolveCountry(null, null, null, "Primeira Liga"))
        assertEquals("US", BroadcastGrouping.resolveCountry(null, null, null, "MLS"))
        assertEquals("US", BroadcastGrouping.resolveCountry(null, null, null, "NBA"))

        // Superligi străine
        assertEquals("DK", BroadcastGrouping.resolveCountry(null, null, null, "Danish Superliga"))
        assertEquals("RS", BroadcastGrouping.resolveCountry(null, null, null, "Serbian Superliga"))

        // Competiții internaționale fără țară certă -> null
        assertNull(BroadcastGrouping.resolveCountry(null, null, null, "UEFA Champions League"))
        assertNull(BroadcastGrouping.resolveCountry(null, null, null, "Europa League"))
        assertNull(BroadcastGrouping.resolveCountry(null, null, null, null))
    }

    @Test
    fun `classifyPpvReason clasifica corect UNCONFIRMED_MATCH, SPORT_OR_COUNTRY_MATCH si GENERIC_EVENT_FOLDER`() {
        // 1. UNCONFIRMED_MATCH: titlul conține meci sau oră, dar nu confirmă meciul curent
        val slotMismatchedTeams = EventSlot(
            channelId = 1L,
            channelName = "UK: PPV 01 | Liverpool vs Man City 19:45",
            group = "UK | PPV EVENTS",
            title = "Liverpool vs Man City",
            home = "Liverpool",
            away = "Man City",
            sport = Sport.FOOTBALL,
            competition = null,
            start = startMs,
        )
        assertEquals(PpvAssociationReason.UNCONFIRMED_MATCH, BroadcastGrouping.classifyPpvReason(slotMismatchedTeams, Sport.FOOTBALL, "UK"))

        val slotU21 = EventSlot(
            channelId = 2L,
            channelName = "UK: PPV 02 | Arsenal U21 vs Chelsea U21",
            group = "UK | PPV EVENTS",
            title = "Arsenal U21 vs Chelsea U21",
            home = "Arsenal U21",
            away = "Chelsea U21",
            sport = Sport.FOOTBALL,
            competition = null,
            start = startMs,
        )
        assertEquals(PpvAssociationReason.UNCONFIRMED_MATCH, BroadcastGrouping.classifyPpvReason(slotU21, Sport.FOOTBALL, "UK"))

        // 2. SPORT_OR_COUNTRY_MATCH: canal/folder fără meci specific, dar cu potrivire sport sau țară
        val slotMatchingCountry = EventSlot(
            channelId = 3L,
            channelName = "RO: EVENT 01",
            group = "RO | EVENIMENTE",
            title = null,
            home = null,
            away = null,
            sport = null,
            competition = null,
            start = null,
        )
        assertEquals(PpvAssociationReason.SPORT_OR_COUNTRY_MATCH, BroadcastGrouping.classifyPpvReason(slotMatchingCountry, Sport.FOOTBALL, "RO"))

        val slotMatchingSport = EventSlot(
            channelId = 4L,
            channelName = "FOOTBALL PPV 01",
            group = "FOOTBALL EVENTS",
            title = null,
            home = null,
            away = null,
            sport = Sport.FOOTBALL,
            competition = null,
            start = null,
        )
        assertEquals(PpvAssociationReason.SPORT_OR_COUNTRY_MATCH, BroadcastGrouping.classifyPpvReason(slotMatchingSport, Sport.FOOTBALL, "DE"))

        // 3. GENERIC_EVENT_FOLDER: fără meci specific și fără potrivire sport/țară
        val slotGenericPeacock = EventSlot(
            channelId = 5L,
            channelName = "Peacock 05",
            group = "USA | PEACOCK PPV",
            title = null,
            home = null,
            away = null,
            sport = null,
            competition = null,
            start = null,
        )
        assertEquals(PpvAssociationReason.GENERIC_EVENT_FOLDER, BroadcastGrouping.classifyPpvReason(slotGenericPeacock, Sport.FOOTBALL, "RO"))

        val slotGenericDazn = EventSlot(
            channelId = 6L,
            channelName = "DAZN PPV 02",
            group = "DAZN EVENTS",
            title = null,
            home = null,
            away = null,
            sport = null,
            competition = null,
            start = null,
        )
        assertEquals(PpvAssociationReason.GENERIC_EVENT_FOLDER, BroadcastGrouping.classifyPpvReason(slotGenericDazn, Sport.FOOTBALL, "RO"))
    }

    @Test
    fun `BroadcastGrouping group grupeaza variantele pe post, separa PPV confirmat si foldere neconfirmate`() {
        val srcDigi4k = MatchSource("d1", "ro:digi sport 1", "ro", Quality.UHD, Confidence.STATION, station = "Digi Sport 1")
        val srcDigiFhd = MatchSource("d2", "ro:digi sport 1", "ro", Quality.FHD, Confidence.STATION, station = "Digi Sport 1")
        val srcDigiHd = MatchSource("d3", "ro:digi sport 1", "ro", Quality.HD, Confidence.STATION, station = "Digi Sport 1")

        val srcPrimaFhd = MatchSource("p1", "ro:prima sport 1", "ro", Quality.FHD, Confidence.EPG, station = "Prima Sport 1")

        val srcPpvConfirmed = MatchSource("101", "uk:ppv 01", "en", Quality.FHD, Confidence.EVENT)
        val srcPpvConfirmed4k = MatchSource("101", "uk:ppv 01", "en", Quality.UHD, Confidence.EVENT)

        val srcGuessGeneric = MatchSource("g1", "es:dazn 1", "es", Quality.HD, Confidence.STATION_GENERIC, station = "DAZN")
        val srcElsewhere = MatchSource("e1", "uk:sky sport main event", "en", Quality.FHD, Confidence.ELSEWHERE, airing = "Snooker")
        val srcRejected = MatchSource("r1", "uk:bad stream", "en", Quality.SD, Confidence.STATION, rejected = true)

        val allSources = listOf(
            srcDigi4k, srcDigiFhd, srcDigiHd,
            srcPrimaFhd,
            srcPpvConfirmed, srcPpvConfirmed4k,
            srcGuessGeneric,
            srcElsewhere,
            srcRejected,
        )

        val confirmedSlot = EventSlot(
            channelId = 101L,
            channelName = "UK: PPV 01 | Arsenal vs Chelsea 19:45",
            group = "UK | PPV EVENTS",
            title = "Arsenal vs Chelsea",
            home = "Arsenal",
            away = "Chelsea",
            sport = Sport.FOOTBALL,
            competition = "Premier League",
            start = startMs,
        )

        val unconfirmedSlot1 = EventSlot(
            channelId = 201L,
            channelName = "UK: PPV 93 | Liverpool vs Man City",
            group = "UK | PPV EVENTS",
            title = "Liverpool vs Man City",
            home = "Liverpool",
            away = "Man City",
            sport = Sport.FOOTBALL,
            competition = "Premier League",
            start = startMs,
        )

        val unconfirmedSlot2 = EventSlot(
            channelId = 301L,
            channelName = "Peacock 05",
            group = "USA | PEACOCK PPV",
            title = null,
            home = null,
            away = null,
            sport = null,
            competition = null,
            start = null,
        )

        val announced = listOf(
            TvStation("Digi Sport 1", "Romania"),
            TvStation("Prima Sport 1", "Romania"),
            TvStation("DAZN", "Spain"),
        )

        val epgMap = mapOf(
            "ro:prima sport 1" to BroadcastWindow(startMs - 900_000, endMs + 900_000), // studio EPG
        )

        val structured = BroadcastGrouping.group(
            sources = allSources,
            eventSlots = listOf(confirmedSlot, unconfirmedSlot1, unconfirmedSlot2),
            matchStartMs = startMs,
            matchEndMs = endMs,
            matchSport = Sport.FOOTBALL,
            matchCompetition = "Premier League",
            announcedStations = announced,
            epgProgrammes = epgMap,
        )

        // 1. Posturi liniare principale
        assertEquals(2, structured.broadcastStations.size)

        // Prima Sport 1 (EPG -> confidence mai bun)
        val primaGroup = structured.broadcastStations.first { it.stationName == "Prima Sport 1" }
        assertEquals("RO", primaGroup.country)
        assertEquals(1, primaGroup.variants.size)
        assertEquals(Confidence.EPG, primaGroup.confidence)
        // A preluat fereastra EPG
        assertEquals(startMs - 900_000, primaGroup.broadcastWindow.startMs)
        assertEquals(endMs + 900_000, primaGroup.broadcastWindow.endMs)

        // Digi Sport 1 (STATION) - grupate cele 3 variante
        val digiGroup = structured.broadcastStations.first { it.stationName == "Digi Sport 1" }
        assertEquals("RO", digiGroup.country)
        assertEquals(3, digiGroup.variants.size)
        assertEquals("3 variante", digiGroup.variantCountText)
        assertEquals(Quality.UHD, digiGroup.variants.first().quality) // sortate descrescător după calitate
        assertEquals(startMs, digiGroup.broadcastWindow.startMs) // fallback meci

        // 2. PPV Confirmat
        assertEquals(1, structured.confirmedPpv.size)
        val feed = structured.confirmedPpv.single()
        assertEquals(confirmedSlot, feed.slot)
        assertEquals(2, feed.sources.size) // UHD și FHD grupate pe același feed

        // 3. Foldere PPV neconfirmate
        assertEquals(2, structured.unconfirmedPpvFolders.size)
        val unconfirmedMatchGroup = structured.unconfirmedPpvFolders.first { it.folderName == "UK | PPV EVENTS" }
        assertEquals(PpvAssociationReason.UNCONFIRMED_MATCH, unconfirmedMatchGroup.reason)

        val genericGroup = structured.unconfirmedPpvFolders.first { it.folderName == "USA | PEACOCK PPV" }
        assertEquals(PpvAssociationReason.GENERIC_EVENT_FOLDER, genericGroup.reason)

        // 4. Guesses, Elsewhere, Rejected
        assertEquals(1, structured.guesses.size)
        assertEquals("es:dazn 1", structured.guesses.single().key)

        assertEquals(1, structured.elsewhere.size)
        assertEquals("uk:sky sport main event", structured.elsewhere.single().key)

        assertEquals(1, structured.rejected.size)
        assertEquals("uk:bad stream", structured.rejected.single().key)

        // Verificăm proprietățile agregate
        assertTrue(structured.hasSureSources)
        assertEquals(4, structured.allLinearCount)
        assertEquals(2, structured.allConfirmedPpvCount)
    }

    @Test
    fun `MatchSources structure delegare corecta din MatchLists`() {
        val src = MatchSource("ch1", "ro:digi sport 1", "ro", Quality.FHD, Confidence.STATION, station = "Digi Sport 1")
        val structured = MatchSources.structure(
            sources = listOf(src),
            matchStartMs = startMs,
            matchEndMs = endMs,
            matchSport = Sport.FOOTBALL,
            matchCompetition = "SuperLiga",
        )
        assertEquals(1, structured.broadcastStations.size)
        val g = structured.broadcastStations.single()
        assertEquals("Digi Sport 1", g.stationName)
        assertEquals("RO", g.country)
        assertEquals("Digi Sport 1 [RO] · 1 variantă · De la 21:45 (21:45–23:45)", g.headerText(bucharest))
    }
}
