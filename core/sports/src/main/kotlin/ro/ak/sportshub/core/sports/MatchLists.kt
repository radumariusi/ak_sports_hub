package ro.ak.sportshub.core.sports

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import ro.ak.sportshub.core.common.ChannelFamilies
import ro.ak.sportshub.core.common.ChannelFamily
import ro.ak.sportshub.core.common.SourceCandidate
import ro.ak.sportshub.core.common.SourceRanking
import ro.ak.sportshub.core.model.Quality
import ro.ak.sportshub.core.model.SourcePreferences

/** Taburile Sports Hub. */
enum class MatchTab(val label: String) {
    LIVE("LIVE"), TODAY("Azi"), TOMORROW("Mâine"), WEEK("Toată săptămâna"), FAVORITES("Favorite"),
}

/** Echipele, competițiile și sporturile favorite (setări). */
data class SportsFavorites(
    val teams: List<String> = emptyList(),
    val competitions: List<String> = emptyList(),
    val sports: Set<Sport> = emptySet(),
    /** Numele urmărite (jucător, pilot, luptător): orice meci sau emisiune care le pomenește e favorit. */
    val names: List<String> = emptyList(),
) {
    fun isFavorite(m: Match): Boolean =
        (m.sport != null && m.sport in sports) ||
            teams.any { t -> TeamNames.covers(t, m.home) || TeamNames.covers(t, m.away) } ||
            competitions.any { c -> m.competition != null && NameSeeds.sameCompetition(c, m.competition) } ||
            (names.isNotEmpty() && FollowedNames.mentionsAny(names, m.home, m.away, m.competition))

    fun isName(name: String): Boolean = names.any { Sport.fold(it) == Sport.fold(name) }

    fun isTeam(name: String): Boolean = teams.any { TeamNames.covers(it, name) }

    /** Echipa [name] e favorită (sau cuprinsă de o favorită, ca echipa U21 de „Manchester United”)? */
    fun coversEither(home: String, away: String): Boolean = isTeam(home) || isTeam(away)

    fun isCompetition(name: String?): Boolean = name != null && competitions.any { NameSeeds.sameCompetition(it, name) }
}

/** Ce știm despre sursele găsite pentru un meci (pentru filtre și pentru listă). */
data class SourceSummary(
    /** Sursele găsite (fără cele respinse de tine), inclusiv presupunerile din drepturile TV. */
    val count: Int = 0,
    val languages: Set<String> = emptySet(),
    val best: Quality = Quality.UNKNOWN,
    /** Câte din [count] sunt găsite efectiv (EPG, post anunțat, confirmate), nu presupuse. */
    val sure: Int = count,
) {
    companion object {
        val NONE = SourceSummary()
    }
}

/** Filtrele listei de meciuri. Null înseamnă „toate”. */
data class MatchFilter(
    val sport: Sport? = null,
    val competition: String? = null,
    /** Text liber: o parte din numele unei echipe. */
    val team: String? = null,
    /** Doar meciuri cu cel puțin o sursă în această limbă. */
    val language: String? = null,
    /** Doar meciuri cu cel puțin o sursă de această calitate sau mai bună. */
    val minQuality: Quality? = null,
    val onlyWithSources: Boolean = false,
) {
    val isEmpty: Boolean
        get() = sport == null && competition == null && team.isNullOrBlank() && language == null && minQuality == null && !onlyWithSources

    fun accepts(m: Match, s: SourceSummary): Boolean {
        if (sport != null && m.sport != sport) return false
        if (competition != null && (m.competition == null || Sport.fold(m.competition) != Sport.fold(competition))) return false
        if (!team.isNullOrBlank()) {
            val t = Sport.fold(team)
            if (!Sport.fold(m.home).contains(t) && !Sport.fold(m.away).contains(t)) return false
        }
        if (onlyWithSources && s.count == 0) return false
        if (language != null && language.lowercase() !in s.languages) return false
        if (minQuality != null && (s.count == 0 || !s.best.isAtLeast(minQuality))) return false
        return true
    }
}

/**
 * Unde se caută sursele (cererea lui Radu): doar pentru meciurile live, de azi și de mâine. Restul săptămânii
 * apare în listă fără surse; le primește când ajunge „mâine”.
 */
object SourceWindow {

    /** Începutul zilei de poimâine (ora locală): meciurile de la ora asta încolo nu au încă surse. */
    fun end(now: Long, zone: ZoneId): Long =
        Instant.ofEpochMilli(now).atZone(zone).toLocalDate().plusDays(2).atStartOfDay(zone).toInstant().toEpochMilli()

    /** Se caută surse pentru [m]? */
    fun searches(m: Match, now: Long, zone: ZoneId): Boolean = m.isLive || m.start < end(now, zone)
}

object MatchLists {

    /** Câte zile arată „Toată săptămâna”, începând de poimâine. */
    const val WEEK_DAYS = 7

    /** Zilele din „Toată săptămâna”: de poimâine, [WEEK_DAYS] zile. */
    fun weekDays(now: Long, zone: ZoneId): List<LocalDate> {
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        return (0 until WEEK_DAYS).map { today.plusDays(2L + it) }
    }

    /** Ziua locală a meciului. */
    fun day(m: Match, zone: ZoneId): LocalDate = Instant.ofEpochMilli(m.start).atZone(zone).toLocalDate()

    fun inTab(m: Match, tab: MatchTab, now: Long, zone: ZoneId, favorite: Boolean): Boolean {
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        val d = day(m, zone)
        return when (tab) {
            MatchTab.LIVE -> m.isLive
            MatchTab.TODAY -> m.isLive || d.isEqual(today)
            MatchTab.TOMORROW -> d.isEqual(today.plusDays(1))
            // Zilele de după mâine (azi și mâine au taburile lor); ziua aleasă se filtrează în ecran (`weekDays`).
            MatchTab.WEEK -> m.status != MatchStatus.FINISHED && !d.isBefore(today.plusDays(2)) && d.isBefore(today.plusDays(2L + WEEK_DAYS))
            MatchTab.FAVORITES -> favorite && m.status != MatchStatus.FINISHED && d.isBefore(today.plusDays(7))
        }
    }

    /** Ordinea din listă: live întâi, apoi după oră; cele încheiate la final. */
    fun sort(matches: List<Match>): List<Match> = matches.sortedWith(
        compareBy<Match> {
            when (it.status) {
                MatchStatus.LIVE -> 0
                MatchStatus.SCHEDULED -> 1
                MatchStatus.FINISHED -> 2
            }
        }.thenBy { it.start }.thenBy { it.title },
    )

    /** Competițiile prezente (pentru filtrul de competiție), cele mai dese întâi. */
    /** Competițiile din listă, cele mai dese întâi; cu [sport], doar ale sportului ales (nu UCL când filtrezi pe golf). */
    fun competitions(matches: List<Match>, sport: Sport? = null): List<String> =
        matches.filter { sport == null || it.sport == sport }
            .mapNotNull { it.competition }.groupingBy { it }.eachCount()
            .entries.sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
            .map { it.key }

    /** Echipele (și sportivii) din listă, doar ale sportului ales, pentru sugestiile filtrului de echipă. */
    fun teams(matches: List<Match>, sport: Sport? = null): List<String> =
        matches.filter { sport == null || it.sport == sport }
            .flatMap { listOf(it.home, it.away) }
            .filter { it.isNotBlank() }
            .groupingBy { it }.eachCount()
            .entries.sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
            .map { it.key }

    /**
     * Filtrul cu alt sport: competiția și echipa care nu apar la sportul nou se scot (UCL nu rămâne lângă golf,
     * Ferrari nu rămâne lângă fotbal). Cu „toate sporturile” nu se scoate nimic.
     */
    fun withSport(filter: MatchFilter, sport: Sport?, matches: List<Match>): MatchFilter {
        if (sport == null) return filter.copy(sport = null)
        val ofSport = matches.filter { it.sport == sport }
        val competition = filter.competition?.takeIf { c ->
            ofSport.any { it.competition != null && Sport.fold(it.competition) == Sport.fold(c) }
        }
        val team = filter.team?.takeIf { t ->
            val f = Sport.fold(t)
            f.isBlank() || ofSport.any { Sport.fold(it.home).contains(f) || Sport.fold(it.away).contains(f) }
        }
        return filter.copy(sport = sport, competition = competition, team = team)
    }
}

/**
 * O sursă găsită pentru un meci: o variantă a unui canal, cu încrederea potrivirii.
 * [T] e rândul de canal al aplicației (în teste, orice).
 */
data class MatchSource<T>(
    val channel: T,
    val groupKey: String,
    val language: String?,
    val quality: Quality,
    val confidence: Confidence,
    /** Postul anunțat de furnizor sau din regula de drepturi, dacă sursa vine din potrivirea pe nume. */
    val station: String? = null,
    /** Ai spus că nu e meciul: apare la final, marcată. */
    val rejected: Boolean = false,
    /** Cum fusese găsită înainte de alegerea ta. */
    val origin: Confidence = confidence,
    /** Ce arată EPG-ul canalului la ora meciului, când e altceva ([Confidence.ELSEWHERE]). */
    val airing: String? = null,
)

object MatchSources {

    /**
     * Sursele unui meci, grupate pe canal și apoi pe variante, în ordinea strictă a încrederii:
     * 0. Confirmate de tine (`CONFIRMED`)
     * 1. Dovedite automat (`EPG`, `EVENT`)
     * 2. Anunțate exact (`STATION`)
     * 3. Presupuse (`STATION_GENERIC`, `LEARNED`, `DEDICATED`, `RIGHTS`)
     * 4. `ELSEWHERE` (bifate „nu transmite”)
     * 5. Respinse (`rejected`)
     * În interiorul fiecărui nivel de certitudine, ordinea urmează preferințele ([SourceRanking]: rezoluție, stabilitate C1, limbă).
     */
    fun <T> order(
        sources: List<MatchSource<T>>,
        isFavorite: Boolean,
        prefs: SourcePreferences,
        /** C1: cum a mers sursa la redare (0 stabilă, 1 necunoscută, 2 instabilă); contează la calitate egală. */
        stability: (MatchSource<T>) -> Int = { 1 },
    ): List<ChannelFamily<MatchSource<T>>> {
        val tiers = sources.groupBy { tierOf(it) }
        return (0..5).flatMap { tier ->
            val part = tiers[tier].orEmpty().sortedBy { it.confidence.ordinal }
            if (part.isEmpty()) return@flatMap emptyList()
            val ranked = SourceRanking.rank(
                part.mapIndexed { i, s -> SourceCandidate(i.toString(), s.language, s.quality, stability(s)) },
                isFavorite = isFavorite,
                prefs = prefs,
            ).map { part[it.id.toInt()] }
            ChannelFamilies.collapse(ranked) { it.groupKey }
        }
    }

    private fun <T> tierOf(s: MatchSource<T>): Int = when {
        s.rejected -> 5
        s.confidence == Confidence.ELSEWHERE -> 4
        s.confidence == Confidence.CONFIRMED -> 0
        s.confidence.direct -> 1
        s.confidence == Confidence.STATION -> 2
        else -> 3
    }

    /**
     * Variantele A+B: separă familiile de surse în:
     * - active (dovedite + anunțate exact; dacă nu există niciuna, include presupunerile);
     * - presupuneri ascunse implicit (când există cel puțin o sursă sigură/anunțată exact);
     * - respinse.
     */
    data class Partition<T>(
        val sureAndExact: List<ChannelFamily<MatchSource<T>>>,
        val guesses: List<ChannelFamily<MatchSource<T>>>,
        val elsewhere: List<ChannelFamily<MatchSource<T>>>,
        val rejected: List<ChannelFamily<MatchSource<T>>>,
    ) {
        val hasSure: Boolean get() = sureAndExact.isNotEmpty()
    }

    /**
     * Partiționarea structurată completă (posturi liniare grupate pe post/țară cu variante și ferestre orare,
     * secțiune dedicată PPV confirmat și foldere PPV neconfirmate transparente).
     */
    fun <T> structure(
        sources: List<MatchSource<T>>,
        eventSlots: List<EventSlot> = emptyList(),
        matchStartMs: Long = 0,
        matchEndMs: Long = 0,
        matchSport: Sport? = null,
        matchCompetition: String? = null,
        announcedStations: List<TvStation> = emptyList(),
        epgProgrammes: Map<String, BroadcastWindow> = emptyMap(),
        channelCountry: (T) -> String? = { null },
    ): StructuredMatchSources<T> = BroadcastGrouping.group(
        sources = sources,
        eventSlots = eventSlots,
        matchStartMs = matchStartMs,
        matchEndMs = matchEndMs,
        matchSport = matchSport,
        matchCompetition = matchCompetition,
        announcedStations = announcedStations,
        epgProgrammes = epgProgrammes,
        channelCountry = channelCountry,
    )

    fun <T> partition(families: List<ChannelFamily<MatchSource<T>>>): Partition<T> {
        val sure = ArrayList<ChannelFamily<MatchSource<T>>>()
        val guesses = ArrayList<ChannelFamily<MatchSource<T>>>()
        val elsewhere = ArrayList<ChannelFamily<MatchSource<T>>>()
        val rejected = ArrayList<ChannelFamily<MatchSource<T>>>()
        for (f in families) {
            val head = f.members.first()
            when {
                head.rejected -> rejected += f
                head.confidence == Confidence.ELSEWHERE -> elsewhere += f
                head.confidence.guess -> guesses += f
                else -> sure += f
            }
        }
        return Partition(sure, guesses, elsewhere, rejected)
    }

    fun <T> summary(all: List<MatchSource<T>>): SourceSummary {
        // Sursele al căror EPG arată altceva nu contează ca surse.
        val valid = all.filterNot { it.rejected || it.confidence == Confidence.ELSEWHERE }
        if (valid.isEmpty()) return SourceSummary.NONE
        val sureOnly = valid.filter { !it.confidence.guess }
        // Când există surse sigure/anunțate exact, sumarul (număr, limbi, calitate) reflectă doar pe ele (A+B).
        val active = sureOnly.ifEmpty { valid }
        return SourceSummary(
            count = active.size,
            languages = active.mapNotNull { it.language?.lowercase() }.toSet(),
            best = active.maxByOrNull { it.quality.rank }?.quality ?: Quality.UNKNOWN,
            sure = sureOnly.size,
        )
    }
}

/** Grupurile de limbi din lista surselor unui meci (cererea lui Radu): limbile tale, apoi cele europene mari, apoi restul. */
enum class LanguageGroup { PREFERRED, EUROPEAN, OTHER }

object LanguageGroups {

    /** Limbile europene mari (după engleză și română): spaniolă, italiană, germană, franceză. */
    val EUROPEAN = setOf("es", "it", "de", "fr")

    private val names = mapOf(
        "en" to "engleză", "ro" to "română", "es" to "spaniolă", "it" to "italiană", "de" to "germană", "fr" to "franceză",
        "pt" to "portugheză", "nl" to "olandeză", "hu" to "maghiară", "pl" to "poloneză", "tr" to "turcă", "el" to "greacă",
        "ar" to "arabă", "ru" to "rusă", "sr" to "sârbă", "hr" to "croată", "bg" to "bulgară", "cs" to "cehă",
    )

    fun name(code: String): String = names[code.lowercase()] ?: code.uppercase()

    fun of(language: String?, preferred: List<String>): LanguageGroup {
        val l = language?.lowercase() ?: return LanguageGroup.OTHER
        return when {
            preferred.any { it.lowercase() == l } -> LanguageGroup.PREFERRED
            l in EUROPEAN -> LanguageGroup.EUROPEAN
            else -> LanguageGroup.OTHER
        }
    }

    /** Titlul grupului: „Engleză și română”, „Limbi europene (spaniolă, italiană, germană, franceză)”, „Alte limbi”. */
    fun label(group: LanguageGroup, preferred: List<String>): String = when (group) {
        LanguageGroup.PREFERRED -> preferred.map { name(it) }.let { n ->
            if (n.size <= 1) n.firstOrNull().orEmpty() else n.dropLast(1).joinToString(", ") + " și " + n.last()
        }.replaceFirstChar { it.uppercase() }.ifEmpty { "Limbile tale" }
        LanguageGroup.EUROPEAN -> "Limbi europene (" + (EUROPEAN.map { it } - preferred.map { it.lowercase() }.toSet()).joinToString(", ") { name(it) } + ")"
        LanguageGroup.OTHER -> "Alte limbi (și necunoscute)"
    }

    /**
     * Familiile de surse (deja în ordinea [MatchSources.order]) pe grupuri de limbi, în ordinea grupurilor; în fiecare
     * grup ordinea rămâne (găsite, presupuse, „EPG-ul arată altceva”). Cele respinse de tine stau separat, la final.
     */
    fun <T> split(
        families: List<ChannelFamily<MatchSource<T>>>,
        preferred: List<String>,
    ): Pair<List<Pair<LanguageGroup, List<ChannelFamily<MatchSource<T>>>>>, List<ChannelFamily<MatchSource<T>>>> {
        val (rejected, kept) = families.partition { it.members.first().rejected }
        val groups = kept.groupBy { of(it.members.first().language, preferred) }
        return LanguageGroup.entries.mapNotNull { g -> groups[g]?.let { g to it } } to rejected
    }
}
