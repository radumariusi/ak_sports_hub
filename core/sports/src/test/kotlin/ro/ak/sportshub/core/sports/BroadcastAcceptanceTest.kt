package ro.ak.sportshub.core.sports

import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import ro.ak.sportshub.core.common.ChannelFamily
import ro.ak.sportshub.core.model.Quality

class BroadcastAcceptanceTest {

    private val bucharestZone: ZoneId = ZoneId.of("Europe/Bucharest")
    private val londonZone: ZoneId = ZoneId.of("Europe/London")

    private fun timeAt(zone: ZoneId, year: Int = 2026, month: Int = 11, day: Int = 15, hour: Int, minute: Int = 0): Long =
        ZonedDateTime.of(year, month, day, hour, minute, 0, 0, zone).toInstant().toEpochMilli()

    private fun <T> dummySource(
        channel: T,
        groupKey: String,
        confidence: Confidence = Confidence.EPG,
        station: String? = null,
        quality: Quality = Quality.FHD,
        language: String? = "ro",
        rejected: Boolean = false,
        airing: String? = null,
    ): MatchSource<T> = MatchSource(
        channel = channel,
        groupKey = groupKey,
        language = language,
        quality = quality,
        confidence = confidence,
        station = station,
        rejected = rejected,
        origin = confidence,
        airing = airing,
    )

    // =========================================================================
    // 1. Formatul Antetului BroadcastStationGroup: „Canal [ȚARĂ] · N variante · De la HH:mm (HH:mm–HH:mm)”
    // =========================================================================

    @Test
    fun `antet canal cu tara si mai multe variante respecta formatul strict`() {
        val startMs = timeAt(bucharestZone, hour = 21, minute = 45)
        val endMs = timeAt(bucharestZone, hour = 23, minute = 45)
        val window = BroadcastWindow(startMs, endMs)

        val sources = listOf(
            dummySource(channel = "digi1_1", groupKey = "digisport1", quality = Quality.FHD),
            dummySource(channel = "digi1_2", groupKey = "digisport1", quality = Quality.HD),
            dummySource(channel = "digi1_3", groupKey = "digisport1", quality = Quality.SD),
        )

        val group = BroadcastStationGroup(
            stationName = "Digi Sport 1",
            country = "RO",
            variants = sources,
            broadcastWindow = window,
            confidence = Confidence.EPG,
        )

        assertEquals("3 variante", group.variantCountText)

        val formattedHeader = buildString {
            append(group.stationName)
            if (!group.country.isNullOrBlank()) append(" [${group.country}]")
            append(" · ")
            append(group.variantCountText)
            append(" · ")
            append(group.broadcastWindow.formatText(bucharestZone))
        }

        assertEquals("Digi Sport 1 [RO] · 3 variante · De la 21:45 (21:45–23:45)", formattedHeader)
        assertEquals("Digi Sport 1 [RO] · 3 variante · De la 21:45 (21:45–23:45)", group.headerText(bucharestZone))
    }

    @Test
    fun `antet canal cu o singura varianta foloseste singularul varianta`() {
        val startMs = timeAt(londonZone, hour = 20, minute = 0)
        val endMs = timeAt(londonZone, hour = 22, minute = 0)
        val window = BroadcastWindow(startMs, endMs)

        val sources = listOf(
            dummySource(channel = "sky_main_1", groupKey = "skysportsmainevent", quality = Quality.UHD),
        )

        val group = BroadcastStationGroup(
            stationName = "Sky Sports Main Event",
            country = "UK",
            variants = sources,
            broadcastWindow = window,
            confidence = Confidence.STATION,
        )

        assertEquals("1 variantă", group.variantCountText)
        assertEquals(
            "Sky Sports Main Event [UK] · 1 variantă · De la 20:00 (20:00–22:00)",
            buildString {
                append(group.stationName)
                if (!group.country.isNullOrBlank()) append(" [${group.country}]")
                append(" · ")
                append(group.variantCountText)
                append(" · ")
                append(group.broadcastWindow.formatText(londonZone))
            },
        )
        assertEquals("1 variantă", group.variantCountText)
    }

    @Test
    fun `antet canal fara tara omite eticheta intre paranteze drepte`() {
        val startMs = timeAt(bucharestZone, hour = 14, minute = 0)
        val endMs = timeAt(bucharestZone, hour = 16, minute = 30)
        val window = BroadcastWindow(startMs, endMs)

        val sources = listOf(
            dummySource(channel = "euro1", groupKey = "eurosport1"),
            dummySource(channel = "euro2", groupKey = "eurosport1"),
        )

        val group = BroadcastStationGroup(
            stationName = "Eurosport 1",
            country = null,
            variants = sources,
            broadcastWindow = window,
            confidence = Confidence.STATION,
        )

        assertEquals("2 variante", group.variantCountText)
        val header = buildString {
            append(group.stationName)
            if (!group.country.isNullOrBlank()) append(" [${group.country}]")
            append(" · ")
            append(group.variantCountText)
            append(" · ")
            append(group.broadcastWindow.formatText(bucharestZone))
        }
        assertEquals("Eurosport 1 · 2 variante · De la 14:00 (14:00–16:30)", header)
        assertFalse(header.contains("["))
        assertFalse(header.contains("]"))
    }

    // =========================================================================
    // 2. Formatarea Fereastrei Orare si Fallback la Intervalul Oficial al Meciului
    // =========================================================================

    @Test
    fun `broadcast window formatText respecta sablonul De la HH mm (HH mm-HH mm)`() {
        val start = timeAt(bucharestZone, hour = 18, minute = 30)
        val end = timeAt(bucharestZone, hour = 20, minute = 30)
        val window = BroadcastWindow(start, end)

        assertEquals("De la 18:30 (18:30–20:30)", window.formatText(bucharestZone))
    }

    @Test
    fun `broadcast window fallback foloseste intervalul meciului sau durata sportului`() {
        val matchStart = timeAt(bucharestZone, hour = 19, minute = 0)
        val matchEnd = timeAt(bucharestZone, hour = 21, minute = 0)

        // Cand matchEndMs > matchStartMs, se foloseste matchEndMs direct.
        val windowWithEnd = BroadcastWindow.forMatch(matchStart, matchEnd, Sport.FOOTBALL)
        assertEquals(matchStart, windowWithEnd.startMs)
        assertEquals(matchEnd, windowWithEnd.endMs)

        // Cand matchEndMs <= matchStartMs, se adauga durata tipica a sportului.
        val windowFallbackSport = BroadcastWindow.forMatch(matchStart, 0L, Sport.FOOTBALL)
        assertEquals(matchStart, windowFallbackSport.startMs)
        assertEquals(matchStart + TimeUnit.MINUTES.toMillis(120), windowFallbackSport.endMs)

        // Cand sportul este null, se foloseste durata implicita DEFAULT_DURATION_MS (150 min).
        val windowFallbackDefault = BroadcastWindow.forMatch(matchStart, 0L, null)
        assertEquals(matchStart, windowFallbackDefault.startMs)
        assertEquals(matchStart + Sport.DEFAULT_DURATION_MS, windowFallbackDefault.endMs)
    }

    // =========================================================================
    // 3. Rezolutia Tarii Canalului (BroadcastGrouping.resolveCountry)
    // =========================================================================

    @Test
    fun `resolveCountry respecta ierarhia stricta de prioritati`() {
        // Regula 1: Tara declarata a postului anuntat castiga mereu.
        assertEquals(
            "RO",
            BroadcastGrouping.resolveCountry(
                stationCountry = "RO",
                channelCountry = "UK",
                groupName = "ES | SPORTS",
                competition = "Premier League",
            ),
        )

        // Regula 2: Daca postul nu are tara declarata, castiga tara canalului.
        assertEquals(
            "UK",
            BroadcastGrouping.resolveCountry(
                stationCountry = null,
                channelCountry = "UK",
                groupName = "ES | SPORTS",
                competition = "SuperLiga",
            ),
        )

        // Regula 3: Prefixul din numele grupului din playlist.
        assertEquals(
            "UK",
            BroadcastGrouping.resolveCountry(
                stationCountry = null,
                channelCountry = null,
                groupName = "UK | SPORTS",
                competition = "SuperLiga",
            ),
        )
        assertEquals(
            "RO",
            BroadcastGrouping.resolveCountry(
                stationCountry = null,
                channelCountry = null,
                groupName = "RO: Sport",
                competition = null,
            ),
        )

        // Regula 4: Fallback la tara competitiei.
        assertEquals(
            "RO",
            BroadcastGrouping.resolveCountry(
                stationCountry = null,
                channelCountry = null,
                groupName = "SPORTS",
                competition = "SuperLiga",
            ),
        )
        assertEquals(
            "UK",
            BroadcastGrouping.resolveCountry(
                stationCountry = null,
                channelCountry = null,
                groupName = null,
                competition = "Premier League",
            ),
        )
        assertEquals(
            "ES",
            BroadcastGrouping.resolveCountry(
                stationCountry = null,
                channelCountry = null,
                groupName = null,
                competition = "LaLiga",
            ),
        )

        // Regula 5: Daca nu se poate deduce cu certitudine, se intoarce null.
        assertNull(
            BroadcastGrouping.resolveCountry(
                stationCountry = null,
                channelCountry = null,
                groupName = "GENERAL",
                competition = "Unknown Cup",
            ),
        )
    }

    // =========================================================================
    // 4. Motive de Asociere PPV Neconfirmat in Limba Romana
    // =========================================================================

    @Test
    fun `motivele de asociere PPV sunt exclusiv in limba romana conform specificatiei`() {
        assertEquals("potrivire sport/țară", PpvAssociationReason.SPORT_OR_COUNTRY_MATCH.label)
        assertEquals("meci neconfirmat", PpvAssociationReason.UNCONFIRMED_MATCH.label)
        assertEquals("folder/canal eveniment generic", PpvAssociationReason.GENERIC_EVENT_FOLDER.label)
    }

    @Test
    fun `classifyPpvReason clasifica corect sloturile PPV neconfirmate`() {
        // Canal generic fara meci specific
        val genericSlot = EventSlot(
            channelId = 101L,
            channelName = "EVENT 05",
            group = "PPV EVENTS",
            title = null,
            home = null,
            away = null,
            sport = null,
            competition = null,
            start = null,
        )
        assertEquals(
            PpvAssociationReason.GENERIC_EVENT_FOLDER,
            BroadcastGrouping.classifyPpvReason(genericSlot, Sport.FOOTBALL, "RO"),
        )

        // Slot cu meci structurat, dar alt meci decat cel curent
        val unconfirmedMatchSlot = EventSlot(
            channelId = 102L,
            channelName = "PPV 02: Liverpool vs Arsenal 18:00",
            group = "PPV EVENTS",
            title = "Liverpool vs Arsenal 18:00",
            home = "Liverpool",
            away = "Arsenal",
            sport = Sport.FOOTBALL,
            competition = "Premier League",
            start = timeAt(bucharestZone, hour = 18),
        )
        assertEquals(
            PpvAssociationReason.UNCONFIRMED_MATCH,
            BroadcastGrouping.classifyPpvReason(unconfirmedMatchSlot, Sport.FOOTBALL, "RO"),
        )

        // Slot care nu are ambele echipe dar potriveste sportul sau tara
        val sportMatchSlot = EventSlot(
            channelId = 103L,
            channelName = "FOTBAL LIVE 01",
            group = "RO SPORTS",
            title = "Fotbal International",
            home = null,
            away = null,
            sport = Sport.FOOTBALL,
            competition = null,
            start = null,
        )
        assertEquals(
            PpvAssociationReason.SPORT_OR_COUNTRY_MATCH,
            BroadcastGrouping.classifyPpvReason(sportMatchSlot, Sport.FOOTBALL, "RO"),
        )
    }

    // =========================================================================
    // 5. Segregarea PPV Confirmat vs Neconfirmat si Pastrarea Listei Principale Curate
    // =========================================================================

    @Test
    fun `segregare surse PPV confirmate vs neconfirmate si canale liniare principale`() {
        val matchStart = timeAt(bucharestZone, hour = 21, minute = 45)
        val matchEnd = timeAt(bucharestZone, hour = 23, minute = 45)

        // 1. Canal liniar confirmat EPG
        val linearSource = dummySource(
            channel = "digi1_channel",
            groupKey = "digisport1",
            confidence = Confidence.EPG,
            station = "Digi Sport 1",
        )

        // 2. Eveniment PPV confirmat (echipele FCSB vs Dinamo)
        val confirmedSlot = EventSlot(
            channelId = 500L,
            channelName = "PPV 01: FCSB vs Dinamo 21:45",
            group = "PPV RO",
            title = "FCSB vs Dinamo 21:45",
            home = "FCSB",
            away = "Dinamo",
            sport = Sport.FOOTBALL,
            competition = "SuperLiga",
            start = matchStart,
        )
        val confirmedPpvSource = dummySource(
            channel = "ppv1_channel",
            groupKey = "ppv01fcsbdinamo",
            confidence = Confidence.EVENT,
        )

        // 3. Sloturi PPV neconfirmate
        val genericSlot = EventSlot(
            channelId = 501L,
            channelName = "EVENT 10",
            group = "PPV EVENTS",
            title = null,
            home = null,
            away = null,
            sport = null,
            competition = null,
            start = null,
        )
        val unconfirmedMatchSlot = EventSlot(
            channelId = 502L,
            channelName = "PPV 02: Rapid vs CFR Cluj",
            group = "PPV RO",
            title = "Rapid vs CFR Cluj",
            home = "Rapid",
            away = "CFR Cluj",
            sport = Sport.FOOTBALL,
            competition = "SuperLiga",
            start = matchStart,
        )

        val unconfirmedSource1 = dummySource(
            channel = "event10_channel",
            groupKey = "event10",
            confidence = Confidence.STATION_GENERIC,
        )
        val unconfirmedSource2 = dummySource(
            channel = "ppv2_channel",
            groupKey = "ppv02rapidcfr",
            confidence = Confidence.STATION_GENERIC,
        )

        // 4. Sursa cu emisiune diferita conform EPG (ELSEWHERE)
        val elsewhereSource = dummySource(
            channel = "eurosport_channel",
            groupKey = "eurosport1",
            confidence = Confidence.ELSEWHERE,
            airing = "Snooker: Campionatul Mondial",
        )

        // 5. Sursa respinsa manual
        val rejectedSource = dummySource(
            channel = "fake_channel",
            groupKey = "fakesport",
            confidence = Confidence.STATION,
            rejected = true,
        )

        val allSources = listOf(
            linearSource,
            confirmedPpvSource,
            unconfirmedSource1,
            unconfirmedSource2,
            elsewhereSource,
            rejectedSource,
        )

        val allSlots = listOf(
            confirmedSlot,
            genericSlot,
            unconfirmedMatchSlot,
        )

        val structured = BroadcastGrouping.group(
            sources = allSources,
            eventSlots = allSlots,
            matchStartMs = matchStart,
            matchEndMs = matchEnd,
            matchSport = Sport.FOOTBALL,
            matchCompetition = "SuperLiga",
            announcedStations = listOf(TvStation("Digi Sport 1", "RO")),
            epgProgrammes = mapOf("digisport1" to BroadcastWindow(matchStart, matchEnd)),
            channelCountry = { if (it == "digi1_channel") "RO" else null },
        )

        // Verificare 1: broadcastStations contine doar postul liniar principal, NU si PPV-urile
        assertEquals(1, structured.broadcastStations.size)
        val mainStation = structured.broadcastStations.first()
        assertEquals("Digi Sport 1", mainStation.stationName)
        assertEquals("RO", mainStation.country)
        assertEquals(1, mainStation.variants.size)
        assertEquals("Digi Sport 1 [RO] · 1 variantă · De la 21:45 (21:45–23:45)", mainStation.headerText(bucharestZone))

        // Verificare 2: confirmedPpv contine strict evenimentul PPV confirmat
        assertEquals(1, structured.confirmedPpv.size)
        val confirmedFeed = structured.confirmedPpv.first()
        assertEquals(confirmedSlot, confirmedFeed.slot)
        assertEquals(1, confirmedFeed.sources.size)
        assertEquals("ppv01fcsbdinamo", confirmedFeed.sources.first().groupKey)

        // Verificare 3: unconfirmedPpvFolders contine folderele neconfirmate grupate transparent cu motive in romana
        assertFalse(structured.unconfirmedPpvFolders.isEmpty())
        val reasons = structured.unconfirmedPpvFolders.map { it.reason }.toSet()
        assertTrue(
            reasons.contains(PpvAssociationReason.GENERIC_EVENT_FOLDER) ||
                reasons.contains(PpvAssociationReason.UNCONFIRMED_MATCH) ||
                reasons.contains(PpvAssociationReason.SPORT_OR_COUNTRY_MATCH),
        )

        // Lista principala NU contine feed-uri neconfirmate
        for (st in structured.broadcastStations) {
            for (v in st.variants) {
                assertFalse("Lista principala nu trebuie sa contina surse neconfirmate", v.groupKey.contains("event10"))
                assertFalse("Lista principala nu trebuie sa contina surse neconfirmate", v.groupKey.contains("rapidcfr"))
            }
        }

        // Verificare 4: elsewhere si rejected sunt partitionate corect
        assertEquals(1, structured.elsewhere.size)
        assertEquals("eurosport1", structured.elsewhere.first().key)

        assertEquals(1, structured.rejected.size)
        assertEquals("fakesport", structured.rejected.first().key)
    }
}
