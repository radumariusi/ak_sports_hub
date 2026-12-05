package ro.ak.sportshub.core.sports

/**
 * O regulă de drepturi TV: meciurile din competițiile [competitions] se transmit de obicei pe [stations]
 * (în țara [country], dacă e dată). Dă surse „presupuse”, care vin după cele găsite efectiv.
 *
 * O competiție se potrivește dacă numele ei (fără diacritice) conține unul din [competitions] ca șir de
 * cuvinte întregi, în aceeași ordine: „england premier league” prinde „England - Premier League”, dar nu
 * „Egyptian Premier League”. De aceea regulile încorporate au mai multe forme ale aceluiași nume.
 */
data class RightsRule(
    val competitions: List<String>,
    val stations: List<String>,
    val country: String? = null,
    val enabled: Boolean = true,
    /** Cuvinte care scot competiția din regulă („afc champions league” nu e Liga Campionilor UEFA). */
    val excludes: List<String> = emptyList(),
    /** Regulă livrată cu aplicația ([PresetRights]), nu scrisă de tine. */
    val preset: Boolean = false,
    /**
     * Furnizorul programului dă posturile acestei țări meci cu meci (ESPN, NHL, MLB pentru SUA): când meciul vine de la
     * el, regula nu mai presupune nimic, contează doar posturile anunțate.
     */
    val listedPerGame: Boolean = false,
    /** Regula prinde doar meciurile acestor echipe (de exemplu NBA în Canada = Toronto Raptors); gol = toate. */
    val teams: List<String> = emptyList(),
) {
    /** Dacă regula se aplică meciului (echipele și furnizorii lui), după ce [appliesTo] a prins competiția. */
    fun appliesToMatch(match: Match): Boolean {
        if (listedPerGame && match.providers.any { it in PER_GAME_PROVIDERS }) return false
        if (teams.isEmpty()) return true
        val sides = " ${Sport.fold(match.home)} | ${Sport.fold(match.away)} "
        return foldedTeams.any { sides.contains(it) }
    }

    private val foldedTeams by lazy { teams.map { " " + Sport.fold(it) + " " }.map { it.replace("  ", " ") } }

    fun appliesTo(competition: String?): Boolean {
        if (!enabled || competition.isNullOrBlank()) return false
        val c = " ${Sport.fold(competition)} "
        return foldedCompetitions.any { c.contains(it) } && foldedExcludes.none { c.contains(it) }
    }

    // Formele fără diacritice, calculate o dată (regulile se verifică pentru fiecare meci).
    private val foldedCompetitions by lazy { competitions.map { Sport.fold(it) }.filter { it.isNotEmpty() }.map { " $it " } }
    private val foldedExcludes by lazy { excludes.map { Sport.fold(it) }.filter { it.isNotEmpty() }.map { " $it " } }

    /** Cheia unei reguli preumplute (pentru oprirea ei). */
    val id: String get() = (competitions.firstOrNull().orEmpty() + "|" + country.orEmpty()).lowercase()

    /** Pentru afișare: „Premier League → Sky Sports Main Event, TNT Sports 1 (UK)”. */
    val label: String
        get() = competitions.firstOrNull().orEmpty() + " → " + stations.joinToString(", ") + (country?.let { " ($it)" } ?: "")
}

/** Furnizorii care dau posturile din SUA meci cu meci. */
internal val PER_GAME_PROVIDERS = setOf(Espn.PROVIDER, UsLeagues.NHL_API, UsLeagues.MLB_API)

/** Regulile cu care pornește aplicația (exemple editabile, nu adevăr absolut). */
object DefaultRights {
    val rules: List<RightsRule> = listOf(
        RightsRule(
            listOf("english premier league", "england premier league", "premier league england"),
            listOf("Sky Sports Main Event", "Sky Sports Premier League", "TNT Sports 1"),
            "UK",
        ),
        RightsRule(
            listOf("uefa champions league", "champions league"),
            listOf("TNT Sports 1", "TNT Sports 2", "TNT Sports 3", "TNT Sports 4"),
            "UK",
        ),
        RightsRule(
            listOf("uefa europa league", "europa league", "uefa conference league", "conference league"),
            listOf("TNT Sports 1", "TNT Sports 2"),
            "UK",
        ),
        RightsRule(
            listOf("romanian liga i", "romanian liga 1", "romania superliga", "romania liga i", "superliga romaniei", "liga 1 romania"),
            listOf("Digi Sport 1", "Digi Sport 2", "Prima Sport 1"),
            "RO",
        ),
        RightsRule(
            listOf("uefa champions league", "champions league"),
            listOf("Digi Sport 1", "Digi Sport 2", "Prima Sport 1"),
            "RO",
        ),
        RightsRule(listOf("formula 1", "formula one", "f1 grand prix"), listOf("Sky Sports F1"), "UK"),
        RightsRule(listOf("nba"), listOf("Sky Sports Main Event", "Sky Sports Arena"), "UK", enabled = false),
    )
}

/** Ce ai spus despre o sursă la un meci: „da, e meciul” sau „nu e”. */
enum class Verdict {
    CONFIRMED,
    REJECTED,

    /**
     * Canalul e bun, dar nu transmite meciul ăsta (cererea lui Radu): rămâne sursă, la final, cu eticheta
     * [NOT_AIRING_NOTE]; nu se învață nimic (alt meci poate fi corect acolo).
     */
    NOT_AIRING,
    ;

    companion object {
        /** Ce scrie la sursa bifată „nu transmite meciul”. */
        const val NOT_AIRING_NOTE = "nu transmite meciul (bifat de tine)"
    }
}

/** Alegerile tale pentru un meci (pe cheia de grupare a canalului), cu momentul ultimei alegeri. */
data class MatchDecisions(val at: Long, val verdicts: Map<String, Verdict>)

/**
 * Ce știe aplicația în plus, de la tine: dicționarul de posturi, regulile de drepturi TV, ce a învățat
 * din confirmări și alias-urile de echipe. Se păstrează în preferințe (nu în baza de date, care e un cache).
 */
data class SportsKnowledge(
    /** Postul (forma [StationIndex.compact]) → cheile de grupare ale canalelor tale care îl difuzează. */
    val stationAliases: Map<String, Set<String>> = emptyMap(),
    /** Post → canal respinse („nu e postul ăsta”): perechi `post|cheie`. */
    val stationBlocks: Set<String> = emptySet(),
    val rules: List<RightsRule> = DefaultRights.rules,
    /** Competiția (fără diacritice) → canalele pe care ai confirmat meciuri din ea. */
    val learnedRights: Map<String, Set<String>> = emptyMap(),
    /** Competiție → canal respinse: perechi `competiție|cheie`. */
    val rightsBlocks: Set<String> = emptySet(),
    /** Alegerile pe meci (id-ul meciului → canal → verdict). */
    val decisions: Map<String, MatchDecisions> = emptyMap(),
    /** Alias de echipă → numele complet („Sepsi” → „Sepsi OSK”). */
    val teamAliases: Map<String, String> = emptyMap(),
    /** Drepturile TV preumplute ([PresetRights]) se folosesc. */
    val presetRights: Boolean = true,
    /** Regulile preumplute oprite de tine ([RightsRule.id]). */
    val disabledPresets: Set<String> = emptySet(),
) {
    /** Regulile tale, apoi cele preumplute (dacă sunt pornite), fără cele oprite. */
    val allRules: List<RightsRule>
        get() = if (!presetRights) rules else rules + PresetRights.rules.map { if (it.id in disabledPresets) it.copy(enabled = false) else it }

    fun verdict(matchId: String, groupKey: String): Verdict? = decisions[matchId]?.verdicts?.get(groupKey)

    /**
     * Ai spus [verdict] despre sursa [source] (cheia [groupKey]) la meciul [match].
     * Pe lângă alegerea pentru meci, se învață:
     * - confirmarea unui post anunțat îl pune în dicționar; respingerea îl scoate pentru totdeauna;
     * - confirmarea unei presupuneri (drepturi TV) sau a unui canal adăugat de mână leagă competiția de canal;
     *   respingerea unei presupuneri o oprește pentru competiția respectivă.
     * Cu [verdict] null se anulează doar alegerea pentru meci.
     */
    fun decide(match: Match, groupKey: String, verdict: Verdict?, source: FoundSource?, now: Long): SportsKnowledge {
        val current = decisions[match.id]?.verdicts.orEmpty()
        val nextVerdicts = if (verdict == null) current - groupKey else current + (groupKey to verdict)
        val nextDecisions = if (nextVerdicts.isEmpty()) decisions - match.id else decisions + (match.id to MatchDecisions(now, nextVerdicts))
        var k = copy(decisions = nextDecisions)
        if (verdict == null || verdict == Verdict.NOT_AIRING) return k
        val comp = match.competition?.let { Sport.fold(it) }?.takeIf { it.isNotEmpty() }
        val station = source?.station?.let { StationIndex.compact(StationNames.splitCountry(it).first) }?.takeIf { it.isNotEmpty() }
        when (source?.origin) {
            Confidence.STATION, Confidence.STATION_GENERIC -> if (station != null) {
                val pair = "$station|$groupKey"
                k = if (verdict == Verdict.CONFIRMED) {
                    k.copy(stationAliases = k.stationAliases.plusTo(station, groupKey), stationBlocks = k.stationBlocks - pair)
                } else {
                    k.copy(stationAliases = k.stationAliases.minusFrom(station, groupKey), stationBlocks = k.stationBlocks + pair)
                }
            }
            Confidence.RIGHTS, Confidence.DEDICATED, Confidence.LEARNED, Confidence.CONFIRMED, null -> if (comp != null) {
                val pair = "$comp|$groupKey"
                k = if (verdict == Verdict.CONFIRMED) {
                    k.copy(learnedRights = k.learnedRights.plusTo(comp, groupKey), rightsBlocks = k.rightsBlocks - pair)
                } else {
                    k.copy(learnedRights = k.learnedRights.minusFrom(comp, groupKey), rightsBlocks = k.rightsBlocks + pair)
                }
            }
            Confidence.ELSEWHERE -> Unit // Nu se ajunge aici: [origin] e felul în care fusese găsită.
            Confidence.EPG, Confidence.EVENT -> Unit // EPG-ul și canalele eveniment n-au ce învăța: doar alegerea pentru meci.
        }
        return k
    }

    /** Alegerile pe meciuri mai vechi decât [before] se uită (meciurile s-au terminat demult). */
    fun prune(before: Long): SportsKnowledge {
        val kept = decisions.filterValues { it.at >= before }
        return if (kept.size == decisions.size) this else copy(decisions = kept)
    }

    /** Legi de mână postul [station] de canalul [groupKey] (dicționarul de posturi). */
    fun addStationAlias(station: String, groupKey: String): SportsKnowledge {
        val s = StationIndex.compact(StationNames.splitCountry(station).first)
        if (s.isEmpty()) return this
        return copy(stationAliases = stationAliases.plusTo(s, groupKey), stationBlocks = stationBlocks - "$s|$groupKey")
    }

    fun removeStationAlias(station: String, groupKey: String): SportsKnowledge =
        copy(stationAliases = stationAliases.minusFrom(station, groupKey))

    fun removeLearned(competition: String, groupKey: String): SportsKnowledge =
        copy(learnedRights = learnedRights.minusFrom(competition, groupKey))

    /** Uită tot ce s-a învățat din confirmări (dicționarul, competițiile, respingerile și alegerile pe meci). */
    fun forgetLearning(): SportsKnowledge =
        copy(stationAliases = emptyMap(), stationBlocks = emptySet(), learnedRights = emptyMap(), rightsBlocks = emptySet(), decisions = emptyMap())

    private companion object {
        fun Map<String, Set<String>>.plusTo(key: String, value: String) = this + (key to (this[key].orEmpty() + value))

        fun Map<String, Set<String>>.minusFrom(key: String, value: String): Map<String, Set<String>> {
            val rest = this[key].orEmpty() - value
            return if (rest.isEmpty()) this - key else this + (key to rest)
        }
    }
}

/** Un canal găsit pentru un meci (cheia de grupare: toate variantele lui), cu încrederea și motivul. */
data class FoundSource(
    val groupKey: String,
    val confidence: Confidence,
    /** Postul anunțat sau din regulă, dacă potrivirea e pe nume de post. */
    val station: String? = null,
    /** Ai spus că nu e meciul: rămâne la final, marcată. */
    val rejected: Boolean = false,
    /** Cum fusese găsită, înainte de alegerea ta (pentru ce se învață din confirmare sau respingere). */
    val origin: Confidence = confidence,
    /** Emisiunea din EPG-ul canalului la ora meciului, când arată altceva ([Confidence.ELSEWHERE]). */
    val airing: String? = null,
)

/**
 * Găsește canalele unui meci, în ordinea încrederii:
 * EPG (sigur) → post anunțat, din dicționar sau după nume (probabil) → competiție confirmată anterior
 * (învățat) → reguli de drepturi TV (presupus). Alegerile tale pe meci au ultimul cuvânt:
 * confirmarea urcă sursa în față, respingerea o coboară la final.
 */
class SourceFinder(private val index: StationIndex, private val knowledge: SportsKnowledge) {

    private val rules = knowledge.allRules

    // Mii de meciuri, dar doar câteva sute de competiții: regulile se aplică o dată pe competiție.
    private val rightsCache = HashMap<String, List<Triple<RightsRule, String, String>>>()

    /** (regula, post, cheia canalului) din regulile de drepturi care prind competiția. */
    private fun rightsFor(competition: String): List<Triple<RightsRule, String, String>> = rightsCache.getOrPut(competition) {
        rules.filter { it.appliesTo(competition) }.flatMap { rule ->
            rule.stations.flatMap { station -> index.find(TvStation(station, rule.country)).map { Triple(rule, station, it) } }
        }
    }

    /**
     * @param epgKeys canalele al căror EPG arată meciul.
     * @param eventKeys canalele EVENT / PPV care au meciul în nume.
     * @param dedicatedKeys canalele dedicate competiției meciului ([DedicatedChannels]).
     * @param otherEventKeys canalele EVENT / PPV care au acum în nume alt meci.
     * @param emptyEventKeys canalele EVENT / PPV care sunt explicit goale acum („No Event”, „Peacock 05” fără meci).
     */
    fun find(
        match: Match,
        epgKeys: Collection<String>,
        eventKeys: Collection<String> = emptyList(),
        dedicatedKeys: Collection<String> = emptyList(),
        otherEventKeys: Set<String> = emptySet(),
        emptyEventKeys: Set<String> = emptySet(),
    ): List<FoundSource> {
        val found = LinkedHashMap<String, FoundSource>()
        fun add(key: String, confidence: Confidence, station: String? = null) {
            val old = found[key]
            if (old == null || confidence.ordinal < old.confidence.ordinal) found[key] = FoundSource(key, confidence, station)
        }

        epgKeys.forEach { add(it, Confidence.EPG) }
        eventKeys.forEach { add(it, Confidence.EVENT) }

        val friendly = match.competition?.let { Sport.fold(it).contains("friendly") } == true
        fun compatible(key: String) = !index.isIncompatible(key, match.sport, friendly)

        // Țările pentru care un furnizor real a anunțat deja posturi exacte (pentru ele nu mai injectăm PresetRights).
        val announcedCountries = HashSet<String>()
        for (st in match.stations) {
            val compact = StationIndex.stationKey(st.name)
            val exact = (knowledge.stationAliases[compact].orEmpty() + index.find(st))
                .filter { "$compact|$it" !in knowledge.stationBlocks && compatible(it) }
            if (exact.isNotEmpty()) {
                val cc = Countries.codes(st.country ?: StationNames.splitCountry(st.name).second)
                announcedCountries += cc
                exact.forEach { add(it, Confidence.STATION, st.name) }
                continue
            }
            // Rețea generică fără număr („DAZN”, „beIN Sports”): doar presupunere, nu sursă exactă.
            index.findGeneric(st)
                .filter { "$compact|$it" !in knowledge.stationBlocks && compatible(it) }
                .forEach { add(it, Confidence.STATION_GENERIC, st.name) }
        }
        // Rețelele de streaming (Peacock, Max, Fubo, Stan…): doar canale care nu sunt goale sau pe alt meci.
        val blockedSlots = otherEventKeys + emptyEventKeys
        for (st in match.stations) {
            val compact = StationIndex.stationKey(st.name)
            index.streamingChannels(st)
                .filter { it !in blockedSlots && "$compact|$it" !in knowledge.stationBlocks && compatible(it) }
                .forEach { add(it, Confidence.DEDICATED, st.name) }
        }

        val comp = match.competition?.let { Sport.fold(it) }?.takeIf { it.isNotEmpty() }
        dedicatedKeys.filter { (comp == null || "$comp|$it" !in knowledge.rightsBlocks) && compatible(it) }
            .forEach { add(it, Confidence.DEDICATED) }
        if (comp != null) {
            knowledge.learnedRights[comp].orEmpty().filter(::compatible).forEach { add(it, Confidence.LEARNED) }
            for ((rule, station, key) in rightsFor(match.competition.orEmpty())) {
                if (!rule.appliesToMatch(match) || !compatible(key)) continue
                if (rule.preset && rule.country != null && Countries.codes(rule.country).any { it in announcedCountries }) continue
                if ("$comp|$key" !in knowledge.rightsBlocks) add(key, Confidence.RIGHTS, station)
            }
        }

        val verdicts = knowledge.decisions[match.id]?.verdicts.orEmpty()
        for ((key, v) in verdicts) {
            val old = found[key]
            when (v) {
                // Un canal adăugat de mână (negăsit altfel) apare tot ca „confirmat”.
                Verdict.CONFIRMED -> found[key] = FoundSource(key, Confidence.CONFIRMED, old?.station, origin = old?.origin ?: Confidence.CONFIRMED)
                Verdict.REJECTED -> if (old != null) found[key] = old.copy(rejected = true)
                Verdict.NOT_AIRING -> if (old != null) found[key] = old.copy(confidence = Confidence.ELSEWHERE, airing = Verdict.NOT_AIRING_NOTE)
            }
        }
        return found.values.toList()
    }

    /** Doar canalele confirmate sau adăugate de tine pentru meci (pentru meciurile de după mâine, fără căutare). */
    fun confirmedOnly(match: Match): List<FoundSource> =
        knowledge.decisions[match.id]?.verdicts.orEmpty().filterValues { it == Verdict.CONFIRMED }.keys
            .map { FoundSource(it, Confidence.CONFIRMED, origin = Confidence.CONFIRMED) }
}

/**
 * Postul anunțat, verificat în EPG: dacă programul canalului arată, la ora meciului, alt meci, canalul nu-l
 * transmite pe al nostru. Sursa „probabilă” (post anunțat) coboară printre presupuneri, iar presupunerile
 * (competiție învățată, canal dedicat, drepturi TV) dispar. Sursele sigure și alegerile tale rămân neatinse.
 */
object BusyChannels {

    /** O emisiune recunoscută ca meciul [matchId] pe un canal. */
    data class Slot(val start: Long, val stop: Long, val matchId: String)

    /** Momentul verificat: puțin după start (emisiunea de dinainte se poate termina cu câteva minute întârziere). */
    private val CHECK_AFTER_START_MS = java.util.concurrent.TimeUnit.MINUTES.toMillis(10)

    private val guesses = setOf(Confidence.STATION, Confidence.STATION_GENERIC, Confidence.LEARNED, Confidence.DEDICATED, Confidence.RIGHTS)

    /**
     * [busy]: cheia de grupare a canalului → meciurile din EPG-ul lui.
     * Dacă EPG-ul canalului arată alt meci la ora meciului nostru, sursa este eliminată complet.
     */
    fun adjust(match: Match, found: List<FoundSource>, busy: Map<String, List<Slot>>): List<FoundSource> {
        if (busy.isEmpty()) return found
        val at = match.start + CHECK_AFTER_START_MS
        return mapNotNullBusy(match, found, busy, at)
    }

    private fun mapNotNullBusy(match: Match, found: List<FoundSource>, busy: Map<String, List<Slot>>, at: Long): List<FoundSource> =
        found.mapNotNull { f ->
            if (f.rejected || f.confidence !in guesses) return@mapNotNull f
            val slots = busy[f.groupKey] ?: return@mapNotNull f
            if (slots.any { it.matchId == match.id }) return@mapNotNull f
            val other = slots.any { at >= it.start && at < it.stop }
            if (other) null else f
        }
}

/**
 * Verificarea agresivă în EPG a surselor nesigure și anunțate: dacă un canal are EPG activ la ora meciului,
 * dar arată o emisiune non-meci (știri, reluare, rezumat, studio, alt sport) sau alt eveniment fără echipele
 * meciului („LaLiga: Betis vs Sevilla” când căutăm „Real Madrid vs Barcelona”), sursa se elimină complet.
 * Un canal fără EPG la ora aceea sau cu un titlu pur generic („Live: Football”, „TBA”, „Premier League Live”) rămâne.
 */
object AiringCheck {

    /** O emisiune a canalului: [text] = titlul, subtitlul și începutul descrierii. */
    data class Airing(val start: Long, val stop: Long, val title: String, val text: String)

    private val CHECK_AFTER_START_MS = java.util.concurrent.TimeUnit.MINUTES.toMillis(10)

    private val checked = setOf(Confidence.STATION, Confidence.STATION_GENERIC, Confidence.LEARNED, Confidence.DEDICATED, Confidence.RIGHTS)

    /** Cuvinte care nu spun ce meci e: un titlu doar din ele e generic. */
    private val generic = setOf(
        "live", "direct", "en", "vivo", "in", "diretta", "directo", "ao", "football", "fotbal", "soccer", "futbol",
        "fussball", "calcio", "voetbal", "sport", "sports", "match", "meci", "game", "tbc", "tba", "tbd", "programme",
        "program", "event", "eveniment", "coverage", "transmisiune", "the", "of", "and", "si", "v", "vs", "hd", "uhd",
        "4k", "fhd", "on", "sky", "tnt", "bt", "digi", "prima", "dazn", "bein", "espn", "eurosport", "canal", "plus",
        "1", "2", "3", "4", "5", "matchday", "football", "basketball", "baschet", "tennis", "tenis", "hockey", "hochei",
    )

    /** Cuvinte din titlul EPG care indică sigur o emisiune/reluare, nu transmisiune live a meciului. */
    private val nonMatchProgramWords = setOf(
        "replay", "reluare", "rezumat", "highlights", "highlight", "best", "magazin", "magazine", "preview", "review",
        "studio", "analysis", "analiza", "stiri", "news", "talk", "show", "goals", "goluri", "classic", "clasic",
        "documentar", "documentary", "repeat", "delayed", "deferred", "inregistrare", "replica", "differita", "sintesi",
        "repeticion", "diferido", "resumen", "rediffusion", "differe", "resume", "wiederholung", "zusammenfassung",
        "aufzeichnung", "reprise", "resumo", "powtorka", "retransmisja", "skrot", "prematch", "postmatch", "countdown",
        "reaction", "debrief", "condensed", "recap", "rewind", "motd", "flashback", "inside", "weekly", "roundup",
    )

    /** Cuvintele din competiție care pot apărea într-un titlu generic de competiție („Premier League Live”). */
    private val genericCompetition = setOf(
        "league", "liga", "cup", "cupa", "copa", "coppa", "coupe", "pokal", "division", "serie", "premier", "first", "second",
        "super", "superliga", "championship", "national", "nationala", "uefa", "fifa", "football", "fotbal", "women", "men",
        "round", "group", "stage", "the", "of", "de", "and",
    )

    private val word = Regex("[a-z0-9]+")

    fun words(text: String): Set<String> = word.findAll(Sport.fold(text)).map { it.value }.toSet()

    fun adjust(match: Match, found: List<FoundSource>, airing: (String) -> List<Airing>?): List<FoundSource> {
        if (found.none { !it.rejected && it.confidence in checked }) return found
        val at = match.start + CHECK_AFTER_START_MS
        val teamTokens = buildSet {
            if (match.away.isBlank()) {
                addAll(EventNames.significant(match.home))
            } else {
                addAll(TeamNames.parts(match.home).longTokens)
                addAll(TeamNames.parts(match.away).longTokens)
                TeamNames.parts(match.home).core.filter { it.length >= 3 }.forEach(::add)
                TeamNames.parts(match.away).core.filter { it.length >= 3 }.forEach(::add)
            }
            removeAll(generic)
        }
        val compTokens = match.competition?.let { words(it) }.orEmpty().filter { it.length >= 3 && it !in genericCompetition }.toSet()
        return found.mapNotNull { f ->
            if (f.rejected || f.confidence !in checked) return@mapNotNull f
            val list = airing(f.groupKey) ?: return@mapNotNull f
            val now = list.filter { at >= it.start && at < it.stop }
            if (now.isEmpty()) return@mapNotNull f
            // Cel puțin o emisiune activă din EPG-ul canalului trebuie să se potrivească (meciul nostru sau slot pur generic).
            val fits = now.any { a ->
                val w = words(a.text)
                val titleW = words(a.title)
                if (titleW.any { it in nonMatchProgramWords }) return@any false
                if (teamTokens.any { it in w }) return@any true
                // Fără echipe: acceptăm doar titluri pur generice („Live Football”, „TBA”, „LaLiga Live”), NU alt meci sau alt sport!
                (w - generic - compTokens).isEmpty()
            }
            if (fits) f else null
        }
    }
}
