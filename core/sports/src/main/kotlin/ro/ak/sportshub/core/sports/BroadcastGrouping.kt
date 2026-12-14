package ro.ak.sportshub.core.sports

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import ro.ak.sportshub.core.common.ChannelFamilies
import ro.ak.sportshub.core.common.ChannelFamily
import ro.ak.sportshub.core.common.ChannelNameParser

/** Fereastra orară de difuzare a unui eveniment sau a unei emisiuni. */
data class BroadcastWindow(
    val startMs: Long,
    val endMs: Long,
) {
    /** Formatare strictă: „De la HH:mm (HH:mm–HH:mm)”. */
    fun formatText(zoneId: ZoneId = ZoneId.systemDefault()): String {
        val startLocal = Instant.ofEpochMilli(startMs).atZone(zoneId).toLocalTime()
        val endLocal = Instant.ofEpochMilli(endMs).atZone(zoneId).toLocalTime()
        val fmt = DateTimeFormatter.ofPattern("HH:mm")
        return "De la ${startLocal.format(fmt)} (${startLocal.format(fmt)}–${endLocal.format(fmt)})"
    }

    companion object {
        /** Fallback când nu există emisiune EPG asociată: intervalul oficial al meciului. */
        fun forMatch(matchStartMs: Long, matchEndMs: Long, sport: Sport? = null): BroadcastWindow {
            val end = if (matchEndMs > matchStartMs) matchEndMs else matchStartMs + (sport?.typicalDurationMs ?: Sport.DEFAULT_DURATION_MS)
            return BroadcastWindow(matchStartMs, end)
        }
    }
}

/**
 * Gruparea canalelor principale de transmisie liniare pe post și țară (stil ArenaNow / Matchday).
 * În UI se afișează în formatul: `Canal [ȚARĂ] · N variante · De la HH:mm (HH:mm–HH:mm)`
 */
data class BroadcastStationGroup<T>(
    val stationName: String,
    val country: String?,
    val variants: List<MatchSource<T>>,
    val broadcastWindow: BroadcastWindow,
    val confidence: Confidence,
) {
    val variantCountText: String
        get() = when (variants.size) {
            1 -> "1 variantă"
            else -> "${variants.size} variante"
        }

    fun headerText(zoneId: ZoneId = ZoneId.systemDefault()): String = buildString {
        append(stationName)
        if (!country.isNullOrBlank()) append(" [$country]")
        append(" · ")
        append(variantCountText)
        append(" · ")
        append(broadcastWindow.formatText(zoneId))
    }

    val headerText: String
        get() = headerText(ZoneId.systemDefault())
}

/** Motivul asocierii unui feed sau folder PPV neconfirmat. */
enum class PpvAssociationReason(val label: String) {
    SPORT_OR_COUNTRY_MATCH("potrivire sport/țară"),
    UNCONFIRMED_MATCH("meci neconfirmat"),
    GENERIC_EVENT_FOLDER("folder/canal eveniment generic"),
}

/** Feed PPV confirmat (are meciul explicit în titlu / slot). */
data class ConfirmedPpvFeed<T>(
    val slot: EventSlot?,
    val sources: List<MatchSource<T>>,
    val broadcastWindow: BroadcastWindow,
)

/** Feed-uri sau foldere PPV neconfirmate grupate transparent. */
data class UnconfirmedPpvGroup<T>(
    val folderName: String,
    val reason: PpvAssociationReason,
    val sources: List<MatchSource<T>>,
)

/**
 * Partiția completă structurată a surselor unui meci (înlocuiește partiția plată anterioară).
 */
data class StructuredMatchSources<T>(
    /** Posturi liniare principale grupate pe post și țară. */
    val broadcastStations: List<BroadcastStationGroup<T>>,
    /** Secțiune dedicată pentru transmisii PPV confirmate. */
    val confirmedPpv: List<ConfirmedPpvFeed<T>>,
    /** Foldere PPV neconfirmate (separate, cu motive de asociere transparente). */
    val unconfirmedPpvFolders: List<UnconfirmedPpvGroup<T>>,
    /** Presupuneri (drepturi TV / rețele generice fără post exact). */
    val guesses: List<ChannelFamily<MatchSource<T>>>,
    /** Sursă confirmată că arată altceva conform EPG. */
    val elsewhere: List<ChannelFamily<MatchSource<T>>>,
    /** Respinse manual. */
    val rejected: List<ChannelFamily<MatchSource<T>>>,
) {
    val hasSureSources: Boolean
        get() = broadcastStations.isNotEmpty() || confirmedPpv.isNotEmpty()

    val allLinearCount: Int
        get() = broadcastStations.sumOf { it.variants.size }

    val allConfirmedPpvCount: Int
        get() = confirmedPpv.sumOf { it.sources.size }
}

/**
 * Motorul unificat de grupare și clasificare a surselor de difuzare.
 */
object BroadcastGrouping {

    private val GROUP_PREFIX_REGEX = Regex("""^\s*[|\[(]?\s*([A-Za-z]{2,3})\s*(?:[|\]):]|\s*[-–—|]\s*)""")
    private val SPLIT_PREFIX_REGEX = Regex("""[\s|:_\-\]]+""")
    private val VS_DASH_REGEX = Regex("""\s+(?i:vs\.?|v\.?|x|×|@)\s+|\s+[-–—/]\s+""")

    private val CANONICAL_COUNTRIES: Map<String, String> = mapOf(
        "romania" to "RO", "ro" to "RO",
        "united kingdom" to "UK", "uk" to "UK", "gb" to "UK", "en" to "UK",
        "england" to "UK", "scotland" to "UK", "wales" to "UK", "great britain" to "UK",
        "spain" to "ES", "espana" to "ES", "es" to "ES",
        "germany" to "DE", "deutschland" to "DE", "de" to "DE", "ger" to "DE",
        "italy" to "IT", "italia" to "IT", "it" to "IT",
        "france" to "FR", "fr" to "FR",
        "portugal" to "PT", "pt" to "PT",
        "netherlands" to "NL", "holland" to "NL", "nl" to "NL",
        "belgium" to "BE", "be" to "BE",
        "turkey" to "TR", "turkiye" to "TR", "türkiye" to "TR", "tr" to "TR",
        "greece" to "GR", "gr" to "GR",
        "united states" to "US", "usa" to "US", "us" to "US",
        "canada" to "CA", "ca" to "CA",
        "australia" to "AU", "au" to "AU",
        "austria" to "AT", "at" to "AT",
        "switzerland" to "CH", "ch" to "CH",
        "poland" to "PL", "pl" to "PL",
        "hungary" to "HU", "hu" to "HU",
        "czech republic" to "CZ", "czechia" to "CZ", "cz" to "CZ",
        "slovakia" to "SK", "sk" to "SK",
        "serbia" to "RS", "rs" to "RS",
        "croatia" to "HR", "hr" to "HR",
        "bulgaria" to "BG", "bg" to "BG",
        "denmark" to "DK", "dk" to "DK",
        "sweden" to "SE", "se" to "SE",
        "norway" to "NO", "no" to "NO",
        "finland" to "FI", "fi" to "FI",
        "ukraine" to "UA", "ua" to "UA",
        "brazil" to "BR", "br" to "BR",
        "argentina" to "AR", "ar" to "AR",
        "mexico" to "MX", "mx" to "MX",
        "ireland" to "IE", "ie" to "IE",
        "saudi arabia" to "SA", "sa" to "SA",
    )

    private val COMPETITION_COUNTRY_MAP: List<Pair<List<String>, String>> = listOf(
        listOf("superliga", "superliga romaniei", "liga 1", "liga i", "cupa romaniei", "liga 2", "liga ii") to "RO",
        listOf("premier league", "epl", "championship", "fa cup", "carabao cup", "carabao", "efl cup", "efl", "wsl", "spfl", "scottish premiership", "scottish cup") to "UK",
        listOf("la liga", "laliga", "copa del rey", "primera division", "segunda division") to "ES",
        listOf("serie a", "serie b", "coppa italia") to "IT",
        listOf("bundesliga", "2 bundesliga", "dfb pokal") to "DE",
        listOf("ligue 1", "ligue 2", "coupe de france") to "FR",
        listOf("eredivisie") to "NL",
        listOf("liga portugal", "primeira liga", "taca de portugal") to "PT",
        listOf("super lig", "süper lig") to "TR",
        listOf("super league greece", "greek cup") to "GR",
        listOf("mls", "nba", "nfl", "nhl", "mlb", "wnba", "ncaaf", "ncaa") to "US",
        listOf("jupiler pro league", "belgian pro league") to "BE",
        listOf("brasileirao") to "BR",
        listOf("primera division argentina") to "AR",
    )

    /**
     * Regula de rezoluție a țării canalului ([ȚARĂ]):
     * 1. Țara declarată a postului anunțat (station.country).
     * 2. Țara extrasă din cheia de grupare sau atributele canalului (ChannelNameParser.country / channelCountry).
     * 3. Prefixul din numele grupului din playlist (ex. „UK | SPORTS” -> „UK”).
     * 4. Fallback la țara competiției (ex. SuperLiga -> „RO”, Premier League -> „UK”, LaLiga -> „ES”).
     * 5. null dacă nu poate fi dedusă cu certitudine (antetul nu va include eticheta între paranteze drepte).
     */
    fun resolveCountry(
        stationCountry: String?,
        channelCountry: String?,
        groupName: String?,
        competition: String?,
    ): String? {
        // 1. Țara declarată a postului anunțat
        normalizeCountryCode(stationCountry)?.let { return it }

        // 2. Țara extrasă din cheia de grupare sau atributele canalului
        normalizeCountryCode(channelCountry)?.let { return it }

        // 3. Prefixul din numele grupului din playlist (ex. „UK | SPORTS” -> „UK”)
        if (!groupName.isNullOrBlank()) {
            GROUP_PREFIX_REGEX.find(groupName)?.let { m ->
                normalizeCountryCode(m.groupValues[1])?.let { return it }
            }
            val firstWord = groupName.trim().split(SPLIT_PREFIX_REGEX).firstOrNull()
            normalizeCountryCode(firstWord)?.let { return it }
        }

        // 4. Fallback la țara competiției
        if (!competition.isNullOrBlank()) {
            val folded = Sport.fold(competition)
            if (folded.contains("danish") || folded.contains("denmark")) return "DK"
            if (folded.contains("serbian") || folded.contains("serbia")) return "RS"

            for ((keywords, countryCode) in COMPETITION_COUNTRY_MAP) {
                if (keywords.any { folded.contains(it) }) return countryCode
            }

            for ((name, countryCode) in CANONICAL_COUNTRIES) {
                if (name.length > 2 && folded.contains(name)) return countryCode
            }
        }

        // 5. null dacă nu poate fi dedusă cu certitudine
        return null
    }

    /** Normalizează un nume de țară sau cod la codul canonic de 2-3 litere cu majuscule. */
    fun normalizeCountryCode(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        val clean = Sport.fold(raw).trim()
        CANONICAL_COUNTRIES[clean]?.let { return it }

        val codes = Countries.codes(raw)
        if (codes.isNotEmpty()) {
            val first = codes.first()
            if (!first.startsWith("?")) {
                return CANONICAL_COUNTRIES[first] ?: first.uppercase()
            }
        }
        if (clean.length in 2..3 && !clean.contains(' ')) {
            return clean.uppercase()
        }
        return null
    }

    /**
     * Clasificarea canalelor / sloturilor PPV neconfirmate:
     * - SPORT_OR_COUNTRY_MATCH: sportul canalului/folderului corespunde sportului meciului sau țara corespunde țării competiției / meciului.
     * - UNCONFIRMED_MATCH: titlul conține structură de meci sau oră, dar nu potrivește ferm ambele echipe ale meciului curent.
     * - GENERIC_EVENT_FOLDER: canal / slot generic fără meci specific („EVENT 05”, „DAZN PPV”, „PEACOCK 03”).
     */
    fun classifyPpvReason(slot: EventSlot, matchSport: Sport?, matchCountry: String?): PpvAssociationReason {
        val hasMatchStructure = !slot.title.isNullOrBlank() && (slot.away != null || VS_DASH_REGEX.containsMatchIn(slot.title))
        val hasTime = slot.start != null
        if (hasMatchStructure || (hasTime && !slot.title.isNullOrBlank())) {
            return PpvAssociationReason.UNCONFIRMED_MATCH
        }

        val slotCountry = resolveCountry(null, null, slot.group, slot.competition)
            ?: resolveCountry(null, null, slot.channelName, null)
        val countryMatches = !matchCountry.isNullOrBlank() && !slotCountry.isNullOrBlank() &&
            slotCountry.equals(matchCountry, ignoreCase = true)

        val slotSport = slot.sport ?: Sport.detect(slot.group, slot.channelName)
        val sportMatches = matchSport != null && slotSport == matchSport

        if (countryMatches || sportMatches) {
            return PpvAssociationReason.SPORT_OR_COUNTRY_MATCH
        }

        return PpvAssociationReason.GENERIC_EVENT_FOLDER
    }

    /**
     * Semnătura și algoritmul unificat de grupare pentru meciuri din Sports Hub.
     */
    fun <T> group(
        sources: List<MatchSource<T>>,
        eventSlots: List<EventSlot>,
        matchStartMs: Long,
        matchEndMs: Long,
        matchSport: Sport?,
        matchCompetition: String?,
        announcedStations: List<TvStation> = emptyList(),
        epgProgrammes: Map<String, BroadcastWindow> = emptyMap(),
        channelCountry: (T) -> String? = { null },
    ): StructuredMatchSources<T> {
        val defaultWindow = BroadcastWindow.forMatch(matchStartMs, matchEndMs, matchSport)
        val matchCountry = resolveCountry(
            stationCountry = announcedStations.firstOrNull()?.country,
            channelCountry = null,
            groupName = null,
            competition = matchCompetition,
        )

        // Indexăm sloturile o singură dată (O(M)) ca să evităm O(N*M) în buclele de potrivire
        fun cleanAlpha(text: String): String = Sport.fold(text).filter { it.isLetterOrDigit() }

        class PrecomputedSlot(
            val slot: EventSlot,
            val groupKey: String,
            val cleanName: String,
            val withoutVs: String,
            val homeClean: String?,
            val awayClean: String?,
        )

        val slotsById = HashMap<Long, EventSlot>(eventSlots.size * 2)
        val slotsByGroupKey = HashMap<String, EventSlot>(eventSlots.size * 2)
        val slotsByCleanName = HashMap<String, EventSlot>(eventSlots.size * 2)
        val slotGroupKeys = HashMap<Long, String>(eventSlots.size * 2)
        val precomputedSlots = ArrayList<PrecomputedSlot>(eventSlots.size)
        val confirmedTeamSlots = ArrayList<EventSlot>()
        for (slot in eventSlots) {
            val gk = ChannelNameParser.parse(slot.channelName, slot.group).groupKey
            val clean = cleanAlpha(slot.channelName)
            slotsById[slot.channelId] = slot
            slotsByGroupKey[gk] = slot
            if (clean.isNotEmpty()) slotsByCleanName.putIfAbsent(clean, slot)
            slotGroupKeys[slot.channelId] = gk
            precomputedSlots += PrecomputedSlot(
                slot = slot,
                groupKey = gk,
                cleanName = clean,
                withoutVs = clean.replace("vs", "").replace("v", ""),
                homeClean = slot.home?.let(::cleanAlpha)?.takeIf { it.isNotEmpty() },
                awayClean = slot.away?.let(::cleanAlpha)?.takeIf { it.isNotEmpty() },
            )
            if (slot.home != null && slot.away != null) confirmedTeamSlots += slot
        }

        fun findSlotFor(source: MatchSource<T>): EventSlot? {
            val id = extractChannelId(source.channel)
            if (id != null) slotsById[id]?.let { return it }
            slotsByGroupKey[source.groupKey]?.let { return it }

            val srcKey = cleanAlpha(source.groupKey)
            slotsByCleanName[srcKey]?.let { return it }
            val srcChan = extractChannelName(source.channel)?.let(::cleanAlpha).orEmpty()
            if (srcChan.isNotEmpty()) slotsByCleanName[srcChan]?.let { return it }

            // 2. Substring / normalized team match (folosind câmpurile precalculate)
            if (srcKey.isNotEmpty()) {
                for (ps in precomputedSlots) {
                    if (ps.cleanName.isNotEmpty() && (ps.cleanName.contains(srcKey) || ps.withoutVs.contains(srcKey) || srcKey.contains(ps.cleanName))) {
                        return ps.slot
                    }
                    if (ps.homeClean != null && ps.awayClean != null && srcKey.contains(ps.homeClean) && srcKey.contains(ps.awayClean)) {
                        return ps.slot
                    }
                }
            }

            // 3. If source has Confidence.EVENT and there's a confirmed slot with two teams
            if (source.confidence == Confidence.EVENT && confirmedTeamSlots.size == 1) {
                return confirmedTeamSlots[0]
            }

            return null
        }

        // 1. Respinse manual
        val (rejectedSources, kept1) = sources.partition { it.rejected }
        val rejectedFamilies = ChannelFamilies.collapse(rejectedSources) { it.groupKey }

        // 2. Elsewhere (EPG-ul arată altceva)
        val (elsewhereSources, kept2) = kept1.partition { it.confidence == Confidence.ELSEWHERE }
        val elsewhereFamilies = ChannelFamilies.collapse(elsewhereSources) { it.groupKey }

        // 3. Identificare Confirmed PPV vs Unconfirmed PPV vs Guesses vs Linear
        val confirmedPpvSources = ArrayList<MatchSource<T>>()
        val unconfirmedPpvSources = ArrayList<MatchSource<T>>()
        val guessSources = ArrayList<MatchSource<T>>()
        val linearSources = ArrayList<MatchSource<T>>()

        for (s in kept2) {
            val slot = findSlotFor(s)
            val isPpvChannel = s.confidence == Confidence.EVENT || slot != null ||
                EventChannels.isEventChannel(extractChannelName(s.channel) ?: s.groupKey, extractGroupName(s.channel))

            if (isPpvChannel) {
                if (s.confidence == Confidence.EVENT || s.confidence == Confidence.CONFIRMED) {
                    confirmedPpvSources += s
                } else {
                    unconfirmedPpvSources += s
                }
            } else if (s.confidence.guess) {
                guessSources += s
            } else {
                linearSources += s
            }
        }

        // 4. Asamblare Confirmed PPV
        val confirmedPpvGroups = confirmedPpvSources.groupBy { findSlotFor(it)?.channelId ?: it.groupKey }
        val confirmedPpvList = confirmedPpvGroups.values.map { feedSources ->
            val first = feedSources.first()
            val slot = findSlotFor(first)
            val window = feedSources.firstNotNullOfOrNull { epgProgrammes[it.groupKey] }
                ?: slot?.start?.let { BroadcastWindow(it, it + (matchSport?.typicalDurationMs ?: Sport.DEFAULT_DURATION_MS)) }
                ?: defaultWindow
            ConfirmedPpvFeed(slot = slot, sources = feedSources, broadcastWindow = window)
        }

        // 5. Asamblare Unconfirmed PPV Folders
        val confirmedSlotIds = confirmedPpvList.mapNotNull { it.slot?.channelId }.toSet()
        val remainingSlots = eventSlots.filter { it.channelId !in confirmedSlotIds }

        // Corelăm sursele neconfirmate cu sloturile rămase sau creăm sloturi sintetice pentru sursele neconfirmate fără slot
        val unconfirmedFeedBuckets = LinkedHashMap<Pair<String, PpvAssociationReason>, MutableList<MatchSource<T>>>()

        // Indexăm sursele PPV neconfirmate o singură dată după channelId și groupKey (O(N))
        val unconfirmedById = HashMap<Long, MutableList<MatchSource<T>>>()
        val unconfirmedByGroupKey = HashMap<String, MutableList<MatchSource<T>>>()
        for (s in unconfirmedPpvSources) {
            extractChannelId(s.channel)?.let { id ->
                unconfirmedById.getOrPut(id) { ArrayList() } += s
            }
            unconfirmedByGroupKey.getOrPut(s.groupKey) { ArrayList() } += s
        }

        // Adăugăm sloturile active din playlist în O(M)
        for (slot in remainingSlots) {
            val folder = slot.group?.trim()?.ifEmpty { null } ?: "PPV"
            val reason = classifyPpvReason(slot, matchSport, matchCountry)
            val bucket = unconfirmedFeedBuckets.getOrPut(folder to reason) { ArrayList() }
            unconfirmedById[slot.channelId]?.let { bucket.addAll(it) }
            slotGroupKeys[slot.channelId]?.let { gk ->
                unconfirmedByGroupKey[gk]?.let { bucket.addAll(it) }
            }
        }

        // Pentru sursele neconfirmate care nu aveau un slot explicit în remainingSlots
        val handledSourceKeys = unconfirmedFeedBuckets.values.flatten().map { it.groupKey }.toSet()
        for (s in unconfirmedPpvSources) {
            if (s.groupKey !in handledSourceKeys) {
                val groupTitle = extractGroupName(s.channel)
                val chName = extractChannelName(s.channel) ?: s.groupKey
                val syntheticSlot = EventChannels.parse(
                    channelId = extractChannelId(s.channel) ?: 0L,
                    name = chName,
                    group = groupTitle,
                    now = matchStartMs,
                    zone = ZoneId.systemDefault(),
                    usePrefixZone = true,
                )
                val folder = groupTitle?.trim()?.ifEmpty { null } ?: "PPV"
                val reason = classifyPpvReason(syntheticSlot, matchSport, matchCountry)
                unconfirmedFeedBuckets.getOrPut(folder to reason) { ArrayList() }.add(s)
            }
        }

        val unconfirmedPpvList = unconfirmedFeedBuckets.map { (key, srcs) ->
            val (folder, reason) = key
            UnconfirmedPpvGroup(folderName = folder, reason = reason, sources = srcs.distinct())
        }.sortedWith(compareBy<UnconfirmedPpvGroup<T>> { it.reason.ordinal }.thenBy { it.folderName })

        // 6. Asamblare Canale Principale Liniare (BroadcastStationGroup)
        val stationGroupsMap = linearSources.groupBy { s ->
            val stName = resolveStationName(s, announcedStations)
            val stCountry = announcedStations.firstOrNull { it.name.equals(stName, ignoreCase = true) }?.country
            val chCountry = channelCountry(s.channel) ?: s.groupKey.substringBefore(':', "").takeIf { it.isNotEmpty() }
            val grpName = extractGroupName(s.channel)
            val country = resolveCountry(stCountry, chCountry, grpName, matchCompetition)
            stName.lowercase().trim() to (country?.uppercase())
        }

        val broadcastStationGroups = stationGroupsMap.values.map { variants ->
            val first = variants.first()
            val stationName = resolveStationName(first, announcedStations)
            val stCountry = announcedStations.firstOrNull { it.name.equals(stationName, ignoreCase = true) }?.country
            val chCountry = channelCountry(first.channel) ?: first.groupKey.substringBefore(':', "").takeIf { it.isNotEmpty() }
            val grpName = extractGroupName(first.channel)
            val country = resolveCountry(stCountry, chCountry, grpName, matchCompetition)

            val window = variants.firstNotNullOfOrNull { epgProgrammes[it.groupKey] } ?: defaultWindow
            val bestConfidence = variants.minByOrNull { it.confidence.ordinal }?.confidence ?: Confidence.STATION

            BroadcastStationGroup(
                stationName = stationName,
                country = country,
                variants = variants.sortedByDescending { it.quality.rank },
                broadcastWindow = window,
                confidence = bestConfidence,
            )
        }.sortedWith(compareBy<BroadcastStationGroup<T>> { it.confidence.ordinal }.thenBy { it.stationName })

        // 7. Guesses
        val guessFamilies = ChannelFamilies.collapse(guessSources) { it.groupKey }

        return StructuredMatchSources(
            broadcastStations = broadcastStationGroups,
            confirmedPpv = confirmedPpvList,
            unconfirmedPpvFolders = unconfirmedPpvList,
            guesses = guessFamilies,
            elsewhere = elsewhereFamilies,
            rejected = rejectedFamilies,
        )
    }

    private fun <T> resolveStationName(source: MatchSource<T>, announcedStations: List<TvStation>): String {
        if (!source.station.isNullOrBlank()) return source.station
        val rawName = extractChannelName(source.channel)
        if (!rawName.isNullOrBlank()) {
            val parsed = ChannelNameParser.parse(rawName).displayName
            if (parsed.isNotBlank()) return parsed
        }
        val announcedMatch = announcedStations.firstOrNull {
            StationIndex.stationKey(it.name) == StationIndex.stationKey(source.groupKey)
        }
        if (announcedMatch != null) return announcedMatch.name

        val core = source.groupKey.substringAfter(':')
        return core.split(' ').filter { it.isNotEmpty() }.joinToString(" ") { it.replaceFirstChar(Char::uppercase) }
    }

    private fun extractChannelId(channel: Any?): Long? = when (channel) {
        is Number -> channel.toLong()
        is String -> channel.toLongOrNull()
        null -> null
        else -> runCatching {
            val getter = channel.javaClass.methods.firstOrNull {
                it.name == "getId" || it.name == "getChannelId" || it.name == "id" || it.name == "channelId"
            }
            (getter?.invoke(channel) as? Number)?.toLong()
        }.getOrNull()
    }

    private fun extractChannelName(channel: Any?): String? = when (channel) {
        is String -> channel
        null -> null
        else -> runCatching {
            val getter = channel.javaClass.methods.firstOrNull {
                it.name == "getName" || it.name == "getChannelName" || it.name == "getDisplayName" ||
                    it.name == "name" || it.name == "channelName" || it.name == "displayName"
            }
            getter?.invoke(channel)?.toString()
        }.getOrNull()
    }

    private fun extractGroupName(channel: Any?): String? = when (channel) {
        null -> null
        else -> runCatching {
            val getter = channel.javaClass.methods.firstOrNull {
                it.name == "getGroupName" || it.name == "getGroup" || it.name == "groupName" || it.name == "group"
            }
            getter?.invoke(channel)?.toString()
        }.getOrNull()
    }
}
