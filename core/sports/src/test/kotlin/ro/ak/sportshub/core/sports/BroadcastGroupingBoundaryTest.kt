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

/**
 * Teste de frontieră și robustețe pentru motorul de grupare a surselor de difuzare (BroadcastGrouping).
 */
class BroadcastGroupingBoundaryTest {

    private val bucharest = ZoneId.of("Europe/Bucharest")
    private val london = ZoneId.of("Europe/London")

    // Sâmbătă 14.11.2026, 23:45 București (trecere peste miezul nopții până la 01:45)
    private val midnightStartMs = ZonedDateTime.of(2026, 11, 14, 23, 45, 0, 0, bucharest).toInstant().toEpochMilli()
    private val midnightEndMs = midnightStartMs + TimeUnit.HOURS.toMillis(2) // 01:45 duminică

    // 1. Single variant vs plural variants
    @Test
    fun `variantCountText distinge strict singular de plural`() {
        val window = BroadcastWindow(midnightStartMs, midnightEndMs)

        // 1 variantă
        val single = BroadcastStationGroup(
            stationName = "Digi Sport 1",
            country = "RO",
            variants = listOf(MatchSource("1", "ro:digi sport 1", "ro", Quality.FHD, Confidence.STATION)),
            broadcastWindow = window,
            confidence = Confidence.STATION,
        )
        assertEquals("1 variantă", single.variantCountText)
        assertEquals("Digi Sport 1 [RO] · 1 variantă · De la 23:45 (23:45–01:45)", single.headerText(bucharest))

        // 2 variante
        val duo = BroadcastStationGroup(
            stationName = "Digi Sport 1",
            country = "RO",
            variants = listOf(
                MatchSource("1", "ro:digi sport 1", "ro", Quality.UHD, Confidence.STATION),
                MatchSource("2", "ro:digi sport 1", "ro", Quality.FHD, Confidence.STATION),
            ),
            broadcastWindow = window,
            confidence = Confidence.STATION,
        )
        assertEquals("2 variante", duo.variantCountText)
        assertEquals("Digi Sport 1 [RO] · 2 variante · De la 23:45 (23:45–01:45)", duo.headerText(bucharest))

        // 5 variante
        val penta = BroadcastStationGroup(
            stationName = "Digi Sport 1",
            country = "RO",
            variants = (1..5).map { MatchSource("$it", "ro:digi sport 1", "ro", Quality.HD, Confidence.STATION) },
            broadcastWindow = window,
            confidence = Confidence.STATION,
        )
        assertEquals("5 variante", penta.variantCountText)
    }

    // 2. Fereastră orară care trece peste miezul nopții și capete invalide/zero
    @Test
    fun `BroadcastWindow gestioneaza trecerea peste miezul noptii`() {
        val window = BroadcastWindow(midnightStartMs, midnightEndMs)
        val textRo = window.formatText(bucharest)
        assertEquals("De la 23:45 (23:45–01:45)", textRo)

        val textUk = window.formatText(london)
        assertEquals("De la 21:45 (21:45–23:45)", textUk)
    }

    @Test
    fun `BroadcastWindow fallback pentru capete invalide, zero sau mai mici decat startul`() {
        // matchEndMs = 0
        val wZero = BroadcastWindow.forMatch(midnightStartMs, 0L, Sport.FOOTBALL)
        assertEquals(midnightStartMs, wZero.startMs)
        assertEquals(midnightStartMs + TimeUnit.MINUTES.toMillis(120), wZero.endMs)

        // matchEndMs negativ
        val wNeg = BroadcastWindow.forMatch(midnightStartMs, -5000L, Sport.BASKETBALL)
        assertEquals(midnightStartMs, wNeg.startMs)
        assertEquals(midnightStartMs + TimeUnit.MINUTES.toMillis(150), wNeg.endMs)

        // matchEndMs egal cu matchStartMs (eveniment instantaneu eronat)
        val wEqual = BroadcastWindow.forMatch(midnightStartMs, midnightStartMs, null)
        assertEquals(midnightStartMs, wEqual.startMs)
        assertEquals(midnightStartMs + Sport.DEFAULT_DURATION_MS, wEqual.endMs)

        // matchEndMs mai mic decât startul
        val wBefore = BroadcastWindow.forMatch(midnightStartMs, midnightStartMs - 1000L, null)
        assertEquals(midnightStartMs, wBefore.startMs)
        assertEquals(midnightStartMs + Sport.DEFAULT_DURATION_MS, wBefore.endMs)
    }

    // 3. Canale cu țară necunoscută sau caractere speciale
    @Test
    fun `resolveCountry gestioneaza tara necunoscuta, caractere speciale si lipsa prefixului`() {
        // Fără nicio informație de țară certă
        val cNull = BroadcastGrouping.resolveCountry(
            stationCountry = null,
            channelCountry = null,
            groupName = null,
            competition = null,
        )
        assertNull(cNull)

        // Competiție fără țară specifică
        val cUcl = BroadcastGrouping.resolveCountry(
            stationCountry = null,
            channelCountry = null,
            groupName = "SPORTS CHANNELS",
            competition = "UEFA Champions League",
        )
        assertNull(cUcl)

        // Grup cu caractere speciale / delimitatori diverși
        val cBrackets = BroadcastGrouping.resolveCountry(null, null, "[RO] Canale Sport", null)
        assertEquals("RO", cBrackets)

        val cPipes = BroadcastGrouping.resolveCountry(null, null, "|UK| SKY SPORTS", null)
        assertEquals("UK", cPipes)

        val cColon = BroadcastGrouping.resolveCountry(null, null, "ES: Deportes", null)
        assertEquals("ES", cColon)

        // Post cu diacritice sau majuscule/minuscule amestecate
        val cDiacritics = BroadcastGrouping.resolveCountry("România", null, null, null)
        assertEquals("RO", cDiacritics)

        val cTurkey = BroadcastGrouping.resolveCountry("Türkiye", null, null, null)
        assertEquals("TR", cTurkey)
    }

    @Test
    fun `BroadcastStationGroup fara tara omite parantezele patrate in headerText`() {
        val window = BroadcastWindow(midnightStartMs, midnightEndMs)
        val groupNoCountry = BroadcastStationGroup(
            stationName = "Eurosport 1",
            country = null,
            variants = listOf(MatchSource("e1", "eurosport 1", "ro", Quality.FHD, Confidence.STATION)),
            broadcastWindow = window,
            confidence = Confidence.STATION,
        )
        assertEquals("Eurosport 1 · 1 variantă · De la 23:45 (23:45–01:45)", groupNoCountry.headerText(bucharest))
    }

    // 4. Sute de feed-uri PPV neconfirmate: verificare colapsare în foldere și fără scurgere în broadcastStations
    @Test
    fun `sute de canale PPV neconfirmate sunt colapsate in foldere si nu ajung in broadcastStations`() {
        val linearSource1 = MatchSource(
            channel = "digi1",
            groupKey = "ro:digi sport 1",
            language = "ro",
            quality = Quality.FHD,
            confidence = Confidence.STATION,
            station = "Digi Sport 1",
        )
        val linearSource2 = MatchSource(
            channel = "prima1",
            groupKey = "ro:prima sport 1",
            language = "ro",
            quality = Quality.FHD,
            confidence = Confidence.EPG,
            station = "Prima Sport 1",
        )

        // Generăm 300 de sloturi și surse PPV neconfirmate din diverse foldere/grupuri
        val ppvSlots = ArrayList<EventSlot>()
        val ppvSources = ArrayList<MatchSource<String>>()

        for (i in 1..300) {
            val groupFolder = when {
                i <= 100 -> "UK | PPV EVENTS"
                i <= 200 -> "USA | PEACOCK PPV"
                else -> "DAZN PPV"
            }
            val slotId = 1000L + i
            val slot = EventSlot(
                channelId = slotId,
                channelName = "EVENT $i: Team A vs Team B",
                group = groupFolder,
                title = "Other Match $i",
                home = "Team X$i",
                away = "Team Y$i",
                sport = Sport.FOOTBALL,
                competition = null,
                start = midnightStartMs,
            )
            ppvSlots.add(slot)
            ppvSources.add(
                MatchSource(
                    channel = "EVENT $i",
                    groupKey = "ppv:event_$i",
                    language = "en",
                    quality = Quality.HD,
                    confidence = Confidence.DEDICATED, // nu e EVENT sau CONFIRMED
                ),
            )
        }

        val allSources = listOf(linearSource1, linearSource2) + ppvSources

        val t0 = System.currentTimeMillis()
        val structured = BroadcastGrouping.group(
            sources = allSources,
            eventSlots = ppvSlots,
            matchStartMs = midnightStartMs,
            matchEndMs = midnightEndMs,
            matchSport = Sport.FOOTBALL,
            matchCompetition = "SuperLiga",
            announcedStations = listOf(TvStation("Digi Sport 1", "Romania"), TvStation("Prima Sport 1", "Romania")),
        )
        val elapsedMs = System.currentTimeMillis() - t0

        // 1. Posturile liniare primare conțin STRICT cele 2 posturi legitime, fără niciun feed PPV scurs
        assertEquals(2, structured.broadcastStations.size)
        val stationNames = structured.broadcastStations.map { it.stationName }.toSet()
        assertTrue(stationNames.contains("Digi Sport 1"))
        assertTrue(stationNames.contains("Prima Sport 1"))

        // Niciun feed PPV nu s-a scurs în lista primară
        structured.broadcastStations.forEach { group ->
            assertFalse(group.stationName.startsWith("EVENT"))
            assertFalse(group.stationName.contains("PPV"))
        }

        // 2. PPV confirmat este gol (niciun feed din cele 300 nu a confirmat meciul curent)
        assertTrue(structured.confirmedPpv.isEmpty())

        // 3. Toate feed-urile neconfirmate sunt compactate în foldere
        assertTrue(structured.unconfirmedPpvFolders.isNotEmpty())
        // Numărul de foldere trebuie să fie mic (grupate după folderName și reason)
        assertTrue("Folderele PPV neconfirmate trebuie compactate", structured.unconfirmedPpvFolders.size <= 6)

        // 4. Execuție rapidă și eficientă (< 1000ms pentru sute de sloturi)
        assertTrue("Gruparea a 300 de feed-uri PPV trebuie să ruleze sub 1 secundă (a durat ${elapsedMs}ms)", elapsedMs < 1000)
    }
}
