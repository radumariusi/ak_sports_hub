package ro.ak.sportshub.ui.screens

import ro.ak.sportshub.ui.components.ListPadding
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.fillMaxWidth
import ro.ak.sportshub.core.common.ChannelFamily
import ro.ak.sportshub.core.sports.LanguageGroups
import ro.ak.sportshub.ui.components.ReturnFocus
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.Text
import java.time.Instant
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import ro.ak.sportshub.core.common.ChannelFamilies
import ro.ak.sportshub.core.common.SearchText
import ro.ak.sportshub.core.database.ChannelWithPlaylist
import ro.ak.sportshub.core.sports.Confidence
import ro.ak.sportshub.core.sports.DetailsSchedule
import ro.ak.sportshub.core.sports.MatchSource
import ro.ak.sportshub.core.sports.SourceDiagnosis
import ro.ak.sportshub.core.sports.StationNames
import ro.ak.sportshub.core.sports.StationOutcome
import ro.ak.sportshub.core.sports.Verdict
import ro.ak.sportshub.core.sports.Spoilers
import ro.ak.sportshub.data.MatchDetailsState
import ro.ak.sportshub.core.sports.MatchSources
import ro.ak.sportshub.data.orderedSources
import ro.ak.sportshub.core.sports.MatchStatus
import ro.ak.sportshub.core.playlist.Catchup
import ro.ak.sportshub.data.archiveSource
import ro.ak.sportshub.ui.appContainer
import ro.ak.sportshub.ui.components.ActionButton
import ro.ak.sportshub.ui.components.Badge
import ro.ak.sportshub.ui.components.ChoiceDialog
import ro.ak.sportshub.ui.components.EmptyState
import ro.ak.sportshub.ui.components.ListRow
import ro.ak.sportshub.ui.components.rememberReturnFocus
import ro.ak.sportshub.ui.components.QualityBadge
import ro.ak.sportshub.ui.components.VariantQualityBadge
import ro.ak.sportshub.ui.components.SectionLabel
import ro.ak.sportshub.ui.components.TabStrip
import ro.ak.sportshub.ui.components.TextInputDialog
import ro.ak.sportshub.ui.theme.AkColors

private val Tabs = listOf("Surse", "Pre", "Formații", "Live", "Statistici")
private val WhenFormat = DateTimeFormatter.ofPattern("EEEE d MMMM, HH:mm", Locale.forLanguageTag("ro"))

/**
 * Fereastra de previzualizare a unui meci: se deschide înainte de player, iar playerul pornește
 * abia când alegi o sursă. Sursele sunt grupate pe canal și apoi pe variante (calitate, limbă,
 * încredere), în ordinea preferințelor tale; nimic nu e ascuns.
 */
@Composable
fun MatchScreen(
    matchId: String,
    onPlay: (Long) -> Unit,
    /** Deschis din raportul zilei (C4): direct pe „De ce nu are sursă?”. */
    openWhy: Boolean = false,
    onPlayArchive: (channelId: Long, start: Long, end: Long) -> Unit = { _, _, _ -> },
) {
    val container = appContainer()
    val snapshot by container.sports.snapshot.collectAsStateWithLifecycle()
    val settings by container.sportsSettings.settings.collectAsStateWithLifecycle()
    val variantState by container.variantStore.state.collectAsStateWithLifecycle()
    val details = container.matchDetails
    val detailsStates by details.states.collectAsStateWithLifecycle()
    val revealed by details.revealed.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var tab by rememberSaveable { mutableIntStateOf(0) }
    /** Sursa previzualizată în fereastra din dreapta (OK pe o sursă; încă un OK = tot ecranul); un singur stream odată. */
    var previewOf by remember { mutableStateOf<MatchSource<ChannelWithPlaylist>?>(null) }
    /** Sursa pe care s-a ținut OK apăsat: alegerile ei (e meciul, nu e, alt canal în stream). */
    var actionsFor by remember { mutableStateOf<MatchSource<ChannelWithPlaylist>?>(null) }
    /** ◀ ▶ schimbă tabul de oriunde din fereastră, în afară de rândul de taburi și de rândul de butoane. */
    var stripFocused by remember { mutableStateOf(false) }
    var headerFocused by remember { mutableStateOf(false) }
    var tabFocusSignal by remember { mutableIntStateOf(0) }
    /** Căutarea unui canal de adăugat ca sursă: null = închisă, "" = se cere textul. */
    var addQuery by remember { mutableStateOf<String?>(null) }
    /** „De ce nu are sursă?”: în locul listei de surse apar posturile anunțate și ce s-a găsit pentru ele. */
    var showWhy by rememberSaveable { mutableStateOf(openWhy) }
    /** Postul anunțat pe care îl legi de un canal: (post, căutare); căutarea null = se cere textul. */
    var linkStation by remember { mutableStateOf<Pair<String, String?>?>(null) }
    val firstTab = remember { FocusRequester() }

    // La Back din player, focusul revine pe sursa pornită; altfel pe primul tab.
    val returnFocus = rememberReturnFocus()
    LaunchedEffect(Unit) { if (!returnFocus.returning) runCatching { firstTab.requestFocus() } }

    val entry = remember(snapshot, matchId) { snapshot.matches.firstOrNull { it.match.id == matchId } }
    if (entry == null) {
        EmptyState(
            title = if (snapshot.loading) "Se încarcă meciul…" else "Meciul nu mai e în listă",
            hint = "Apasă Înapoi.",
        )
        return
    }
    val m = entry.match
    val currentMatch by rememberUpdatedState(m)
    // Scorul, evenimentele și statisticile live întârziate cât stream-ul (setarea din Sports Hub), reîmprospătate la 5 s.
    var delayTick by remember { androidx.compose.runtime.mutableLongStateOf(0L) }
    LaunchedEffect(Unit) { while (true) { kotlinx.coroutines.delay(5_000); delayTick++ } }
    val rawDetailsState = detailsStates[m.id] ?: MatchDetailsState()
    val detailsState = remember(rawDetailsState, delayTick, settings.streamDelaySeconds) {
        rawDetailsState.copy(details = details.delayedDetails(m, System.currentTimeMillis(), settings.streamDelaySeconds * 1_000L, rawDetailsState.details))
    }
    val event = detailsState.details.event
    val liveStatus = listOfNotNull(event?.status, m.status).maxBy { it.ordinal }
    val hideSpoilers = Spoilers.hide(settings.noSpoilers, m.id in revealed, liveStatus)

    // Pre-meci: se cere o dată la deschidere (doar ce e vechi). Live: la un minut, doar cât stai pe Live sau Statistici.
    // Posturile pe țări (pagina LiveSoccerTV a meciului), dacă sunt vechi.
    LaunchedEffect(matchId) {
        details.refreshPreMatch(currentMatch)
        container.sports.refreshStationsFor(currentMatch)
    }
    val liveTab = tab == 3 || tab == 4
    LaunchedEffect(matchId, liveTab) {
        if (!liveTab) return@LaunchedEffect
        while (isActive) {
            details.refreshLive(currentMatch)
            delay(DetailsSchedule.LIVE_REFRESH_MS)
        }
    }

    val favorite = settings.favorites.isFavorite(m)
    // C1: la calitate egală, sursa care a mers bine la tine urcă (sănătatea se schimbă după fiecare redare).
    val played by container.playbackHealth.state.collectAsStateWithLifecycle()
    val structured = remember(entry, snapshot.events) {
        MatchSources.structure(
            sources = entry.sources,
            eventSlots = snapshot.events.map { it.slot },
            matchStartMs = m.start,
            matchEndMs = m.end,
            matchSport = m.sport,
            matchCompetition = m.competition,
            announcedStations = m.stations,
            channelCountry = { ch: ChannelWithPlaylist ->
                ro.ak.sportshub.core.common.ChannelNameParser.parse(ch.name, ch.groupName).country
            },
        )
    }
    val recommendedSource: MatchSource<ChannelWithPlaylist>? = remember(structured, entry) {
        structured.confirmedPpv.firstOrNull()?.sources?.firstOrNull()
            ?: structured.broadcastStations.firstOrNull()?.variants?.firstOrNull()
            ?: structured.guesses.firstOrNull()?.members?.firstOrNull()
            ?: entry.sources.firstOrNull { !it.rejected && it.confidence != Confidence.ELSEWHERE }
    }

    // Previzualizarea se oprește când pleci de pe tabul Surse.
    LaunchedEffect(tab) { if (tab != 0) previewOf = null }
    BackHandler(enabled = previewOf != null) { previewOf = null }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .onPreviewKeyEvent { e ->
                val code = e.nativeKeyEvent.keyCode
                val arrow = code == android.view.KeyEvent.KEYCODE_DPAD_LEFT || code == android.view.KeyEvent.KEYCODE_DPAD_RIGHT
                if (!arrow || stripFocused || headerFocused) return@onPreviewKeyEvent false
                if (e.type == KeyEventType.KeyDown) {
                    val next = (tab + if (code == android.view.KeyEvent.KEYCODE_DPAD_RIGHT) 1 else -1).coerceIn(0, Tabs.size - 1)
                    if (next != tab) {
                        tab = next
                        showWhy = false
                    }
                    tabFocusSignal++
                }
                true
            }
            .padding(horizontal = 36.dp, vertical = 16.dp),
    ) {
        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            val hs = event?.homeScore ?: m.homeScore
            val aw = event?.awayScore ?: m.awayScore
            val score = if (!hideSpoilers && liveStatus != MatchStatus.SCHEDULED && hs != null && aw != null) "   $hs–$aw" else ""
            // Siglele echipelor (sau a competiției la evenimentele fără echipe), doar dacă se cunosc.
            if (m.away.isNotBlank()) {
                ro.ak.sportshub.ui.components.TeamLogo(m.home, 44.dp, modifier = Modifier.padding(end = 12.dp))
            } else {
                ro.ak.sportshub.ui.components.CompetitionLogo(m.competition, 44.dp, modifier = Modifier.padding(end = 12.dp))
            }
            Text(text = m.title + score, fontSize = 30.sp, fontFamily = ro.ak.sportshub.ui.theme.AkFonts.Condensed, fontWeight = FontWeight.Bold)
            if (m.away.isNotBlank()) ro.ak.sportshub.ui.components.TeamLogo(m.away, 44.dp, modifier = Modifier.padding(start = 12.dp))
            if (liveStatus == MatchStatus.LIVE) Badge(text = "LIVE", color = AkColors.Live, modifier = Modifier.padding(start = 8.dp, top = 6.dp))
            if (favorite) Text(text = "  ★", fontSize = 22.sp, color = AkColors.Accent)
        }
        val start = Instant.ofEpochMilli(m.start).atZone(ZoneId.systemDefault()).format(WhenFormat)
        Text(
            text = listOfNotNull(start, m.sport?.label, m.competition, m.venue).joinToString(" · "),
            fontSize = 14.sp,
            color = AkColors.TextDim,
            modifier = Modifier.padding(top = 2.dp, bottom = 8.dp),
        )
        TabStrip(
            tabs = Tabs,
            selectedIndex = tab,
            onSelect = { tab = it },
            firstTabModifier = Modifier.focusRequester(firstTab),
            modifier = Modifier.onFocusChanged { stripFocused = it.hasFocus },
            focusSignal = tabFocusSignal,
        )
        when (tab) {
            0 -> if (showWhy) {
                WhyNoSource(
                    entry = entry,
                    onBack = { showWhy = false },
                    onLink = { station -> linkStation = station to null },
                    modifier = Modifier.weight(1f),
                )
            } else Row(modifier = Modifier.weight(1f).padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                SourcesList(
                    entry = entry,
                    structured = structured,
                    favorite = favorite,
                    preferred = settings.sourcePreferences.preferredLanguages,
                    hideGuessesWhenSure = settings.hideGuessesWhenSure,
                    previewId = previewOf?.channel?.id,
                    returnFocus = returnFocus,
                    header = {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier
                                .padding(bottom = 4.dp)
                                .onFocusChanged { headerFocused = it.hasFocus }
                                .horizontalScroll(rememberScrollState()),
                        ) {
                            recommendedSource?.let { best ->
                                ActionButton(
                                    text = "▶ Sursa recomandată",
                                    onClick = { returnFocus.clicked("best"); onPlay(best.channel.id) },
                                    modifier = returnFocus.on("best"),
                                )
                            }
                            // Meci început, pe un canal cu arhivă (Xtream): de la fluierul de start.
                            val now = System.currentTimeMillis()
                            if (m.start < now && m.status != MatchStatus.SCHEDULED) {
                                entry.archiveSource(settings)?.let { src ->
                                    if (Catchup.isAvailable(src.catchupDays, m.start, now)) {
                                        ActionButton(
                                            // Meci terminat: reluare, marcată ca atare (playerul arată „RELUARE”, nu „LIVE”).
                                            text = if (m.status == MatchStatus.FINISHED) "⏮ Reluarea" else "⏮ De la început",
                                            onClick = { returnFocus.clicked("archive"); onPlayArchive(src.id, m.start - ARCHIVE_LEAD_MS, m.end) },
                                            modifier = returnFocus.on("archive"),
                                        )
                                    }
                                }
                            }
                            ActionButton(text = "+ Canal", onClick = { addQuery = "" })
                            ActionButton(
                                text = if (entry.summary.sure == 0) "? De ce nu are sursă" else "? De unde vin",
                                onClick = { showWhy = true },
                            )
                            val store = container.sportsSettings
                            // La o cursă sau o gală „echipa” e numele evenimentului: nu se poate marca drept echipă favorită.
                            if (!m.isSingleEvent) {
                                ActionButton(
                                    text = (if (settings.favorites.isTeam(m.home)) "★ " else "☆ ") + m.home,
                                    onClick = { store.toggleFavoriteTeam(m.home) },
                                )
                            }
                            if (m.away.isNotBlank()) {
                                ActionButton(
                                    text = (if (settings.favorites.isTeam(m.away)) "★ " else "☆ ") + m.away,
                                    onClick = { store.toggleFavoriteTeam(m.away) },
                                )
                            }
                            m.competition?.let { c ->
                                ActionButton(
                                    text = (if (settings.favorites.isCompetition(c)) "★ " else "☆ ") + c,
                                    onClick = { store.toggleFavoriteCompetition(c) },
                                )
                            }
                        }
                    },
                    // OK: previzualizare în dreapta; OK pe aceeași sursă: pe tot ecranul. OK lung: alegerile sursei.
                    onClick = { src ->
                        if (previewOf?.channel?.id == src.channel.id) {
                            returnFocus.clicked("s:" + src.channel.id)
                            previewOf = null
                            onPlay(src.channel.id)
                        } else {
                            previewOf = src
                        }
                    },
                    onLongClick = { src -> actionsFor = src },
                    modifier = Modifier.weight(1f),
                )
                SourcePreviewPane(
                    source = previewOf?.let { p -> entry.sources.firstOrNull { it.channel.id == p.channel.id } ?: p },
                    modifier = Modifier.width(420.dp),
                )
            }
            1 -> PreMatchTab(
                match = m,
                state = detailsState,
                hideSpoilers = hideSpoilers,
                sportsDbEnabled = settings.sportsDbEnabled,
                onRefresh = { scope.launch { details.refreshPreMatch(m, force = true) } },
                onReveal = { details.reveal(m.id) },
                modifier = Modifier.weight(1f),
            )
            2 -> LineupsTab(match = m, state = detailsState, modifier = Modifier.weight(1f))
            3 -> LiveTab(
                match = m,
                state = detailsState,
                hideSpoilers = hideSpoilers,
                sportsDbEnabled = settings.sportsDbEnabled,
                onRefresh = { scope.launch { details.refreshLive(m, force = true) } },
                onReveal = { details.reveal(m.id) },
                onHide = { details.hide(m.id) },
                noSpoilersOn = settings.noSpoilers,
                modifier = Modifier.weight(1f),
            )
            else -> StatsTab(
                match = m,
                state = detailsState,
                hideSpoilers = hideSpoilers,
                onRefresh = { scope.launch { details.refreshLive(m, force = true) } },
                onReveal = { details.reveal(m.id) },
                modifier = Modifier.weight(1f),
            )
        }
    }

    actionsFor?.let { held ->
        val src = entry.sources.firstOrNull { it.channel.id == held.channel.id } ?: held
        SourceActions(
            match = m,
            source = src,
            previewing = previewOf?.channel?.id == src.channel.id,
            onDismiss = { actionsFor = null },
            onFull = { returnFocus.clicked("s:" + src.channel.id); actionsFor = null; previewOf = null; onPlay(src.channel.id) },
            onPreview = { actionsFor = null; previewOf = if (previewOf?.channel?.id == src.channel.id) null else src },
        )
    }

    linkStation?.let { (station, query) ->
        if (query == null) {
            TextInputDialog(
                title = "Leagă „$station” de un canal",
                initial = StationNames.splitCountry(station).first,
                hint = "Numele canalului tău care e postul ăsta. Se ține minte în dicționar, pentru toate meciurile.",
                onDismiss = { linkStation = null },
                onConfirm = { text -> linkStation = text.trim().takeIf { it.isNotEmpty() }?.let { station to it } },
            )
        } else {
            ChannelPickerDialog(
                query = query,
                onDismiss = { linkStation = null },
                onPick = { c ->
                    container.sports.linkStation(station, c.groupKey)
                    linkStation = null
                },
            )
        }
    }

    when (val q = addQuery) {
        null -> Unit
        "" -> TextInputDialog(
            title = "Adaugă un canal ca sursă",
            initial = "",
            hint = "Numele canalului (de exemplu: digi sport 1). Se ține minte pentru competiția meciului.",
            onDismiss = { addQuery = null },
            onConfirm = { text -> addQuery = text.trim().ifEmpty { null } },
        )
        else -> ChannelPickerDialog(
            query = q,
            onDismiss = { addQuery = null },
            onPick = { c ->
                container.sports.decide(m, c.groupKey, Verdict.CONFIRMED, null)
                addQuery = null
            },
        )
    }
}

/**
 * Alege un canal după numele căutat [query]: câte un rând pe canal (variantele sunt aceleași),
 * cu numele original, grupul și playlistul.
 */
@Composable
fun ChannelPickerDialog(query: String, onDismiss: () -> Unit, onPick: (ChannelWithPlaylist) -> Unit) {
    val container = appContainer()
    val results by produceState<List<ChannelWithPlaylist>?>(null, query) {
        val fts = SearchText.ftsQuery(query)
        value = if (fts == null) {
            emptyList()
        } else {
            val found = container.database.channels().search(fts, PICKER_LIMIT).first()
            ChannelFamilies.collapse(found) { it.groupKey }.map { it.members.first() }
        }
    }
    val list = results ?: return
    if (list.isEmpty()) {
        ChoiceDialog(
            title = "Niciun canal pentru „$query”",
            options = listOf("Închide"),
            selectedIndex = -1,
            onDismiss = onDismiss,
            onSelect = { onDismiss() },
        )
        return
    }
    ChoiceDialog(
        title = "Canale pentru „$query”",
        options = list.map { c -> "${c.name}  ·  ${c.groupName}  ·  ${c.playlistName}" },
        selectedIndex = -1,
        onDismiss = onDismiss,
        onSelect = { i -> onPick(list[i]) },
    )
}

private const val PICKER_LIMIT = 200

/** „De la început” pornește arhiva cu două minute înainte de ora de start. */
private const val ARCHIVE_LEAD_MS = 120_000L

/** Numele afișate ale furnizorilor de meciuri. */
private val ProviderNames = mapOf(
    "thesportsdb" to "TheSportsDB", "euroleague" to "EuroLeague", "livesoccertv" to "LiveSoccerTV", "sofascore" to "Sofascore",
    "futbolenlatv" to "FutbolEnLaTV", "epg" to "EPG-ul tău", "playlist" to "canale EVENT / PPV",
    "liveonsat" to "LiveOnSat", "fotmob" to "FotMob", "espn" to "ESPN", "nhl" to "NHL", "mlb" to "MLB",
)

/**
 * „De ce nu are sursă?”: de unde vine meciul, posturile anunțate (găsite, din altă țară, respinse, lipsă),
 * EPG-ul, canalele EVENT / PPV și regulile de drepturi TV. OK pe un post lipsă îl leagă de un canal.
 */
@Composable
private fun WhyNoSource(
    entry: ro.ak.sportshub.data.MatchEntry,
    onBack: () -> Unit,
    onLink: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val container = appContainer()
    val knowledge by container.sportsKnowledge.state.collectAsStateWithLifecycle()
    val diagnosis by produceState<SourceDiagnosis?>(null, entry, knowledge) { value = container.sports.diagnose(entry.match.id) }
    val firstRow = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { firstRow.requestFocus() } }
    LazyColumn(contentPadding = ListPadding, modifier = modifier.padding(top = 10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        item { ListRow(title = "← Înapoi la surse", onClick = onBack, modifier = Modifier.focusRequester(firstRow)) }
        val d = diagnosis
        if (d == null) {
            item { Text(text = "Se verifică…", fontSize = 14.sp, color = AkColors.TextDim, modifier = Modifier.padding(14.dp)) }
            return@LazyColumn
        }
        item {
            Text(
                text = "Meciul vine de la: " + d.providers.map { ProviderNames[it] ?: it }.sorted().joinToString(", ") + ". " +
                    "Surse găsite: ${entry.summary.sure} sigure sau probabile, ${entry.summary.count - entry.summary.sure} presupuse.",
                fontSize = 14.sp,
                color = AkColors.TextDim,
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
            )
        }
        item { SectionLabel("Posturi anunțate (OK pe unul lipsă: leagă-l de canalul tău)", modifier = Modifier.padding(top = 6.dp)) }
        if (d.stations.isEmpty()) {
            item {
                Text(
                    text = "Niciun furnizor nu a anunțat posturi pentru meciul ăsta. Posturile vin de la LiveSoccerTV, LiveOnSat și FotMob (fotbal), " +
                        "FutbolEnLaTV (Spania și site-urile surori: Marea Britanie, SUA, Germania…), Sofascore (pe țară), ESPN / NHL / MLB și TheSportsDB; le pornești din Setări → Sports Hub.",
                    fontSize = 13.sp,
                    color = AkColors.TextDim,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp),
                )
            }
        }
        itemsIndexed(d.stations, key = { i, it -> "st:$i:" + it.station.name + "|" + it.station.country }) { _, c ->
            val linkable = c.outcome == StationOutcome.MISSING || c.outcome == StationOutcome.OTHER_COUNTRY
            ListRow(
                title = c.station.name + (c.station.country?.let { " ($it)" } ?: ""),
                subtitle = c.outcome.label + if (c.groupKeys.isNotEmpty() && c.outcome != StationOutcome.MISSING) {
                    ": " + c.groupKeys.take(3).joinToString(", ") { it.substringAfter(':') } + if (c.groupKeys.size > 3) "…" else ""
                } else {
                    ""
                },
                onClick = { if (linkable) onLink(c.station.name) },
                trailing = {
                    Text(
                        text = when (c.outcome) {
                            StationOutcome.FOUND, StationOutcome.FROM_DICTIONARY -> "✓"
                            StationOutcome.BLOCKED -> "✕"
                            else -> "lipsă"
                        },
                        fontSize = 14.sp,
                        color = if (linkable) AkColors.Live else AkColors.TextDim,
                    )
                },
            )
        }
        item { SectionLabel("Celelalte căi", modifier = Modifier.padding(top = 10.dp)) }
        item {
            Text(
                text = listOf(
                    if (d.epgBroadcasts > 0) "EPG: ${d.epgBroadcasts} emisiuni cu meciul pe canalele tale." else
                        "EPG: nicio emisiune cu meciul (canalul care îl transmite poate să nu aibă EPG; vezi Dicționar → Fără EPG).",
                    if (d.eventChannels > 0) "Canale EVENT / PPV: ${d.eventChannels} cu meciul în nume." else
                        "Canale EVENT / PPV: niciunul cu meciul în nume.",
                    if (d.rules.isEmpty()) "Drepturi TV: nicio regulă pentru competiția meciului." else
                        "Drepturi TV: " + d.rules.joinToString("; ") { r ->
                            r.rule.label + " → " + (if (r.groupKeys.isEmpty()) "niciun canal găsit" else "${r.groupKeys.size} canale") +
                                (if (r.missing.isNotEmpty()) " (lipsă: " + r.missing.joinToString(", ") + ")" else "")
                        },
                    if (d.learned > 0) "Învățat: ${d.learned} canale confirmate la alte meciuri din competiție." else null,
                    if (d.rejected > 0) "Respinse de tine la meciul ăsta: ${d.rejected}." else null,
                ).filterNotNull().joinToString("\n"),
                fontSize = 14.sp,
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
            )
        }
    }
}


/**
 * Lista surselor meciului, structurată pe canale principale de transmisie grupate pe post și țară
 * cu intervalul orar de difuzare, transmisii PPV confirmate, foldere PPV neconfirmate transparente,
 * presupuneri (drepturi TV / rețele generice), surse al căror EPG arată altceva și respinse.
 * OK o previzualizează în dreapta, încă un OK pe ea o pornește pe tot ecranul; OK lung: alegerile sursei.
 */
@Composable
private fun SourcesList(
    entry: ro.ak.sportshub.data.MatchEntry,
    structured: ro.ak.sportshub.core.sports.StructuredMatchSources<ChannelWithPlaylist>,
    favorite: Boolean,
    preferred: List<String>,
    hideGuessesWhenSure: Boolean,
    previewId: Long?,
    returnFocus: ReturnFocus,
    header: @Composable () -> Unit,
    onClick: (MatchSource<ChannelWithPlaylist>) -> Unit,
    onLongClick: (MatchSource<ChannelWithPlaylist>) -> Unit,
    modifier: Modifier = Modifier,
) {
    val container = appContainer()
    val variantState by container.variantStore.state.collectAsStateWithLifecycle()
    var showGuesses by rememberSaveable(entry.match.id) { mutableStateOf(false) }
    var expandedStations by rememberSaveable(entry.match.id) { mutableStateOf(setOf<String>()) }
    var expandedPpvFolders by rememberSaveable(entry.match.id) { mutableStateOf(setOf<String>()) }
    val hideGuesses = hideGuessesWhenSure && structured.hasSureSources
    val isEmpty = structured.broadcastStations.isEmpty() &&
        structured.confirmedPpv.isEmpty() &&
        structured.unconfirmedPpvFolders.isEmpty() &&
        structured.guesses.isEmpty() &&
        structured.elsewhere.isEmpty() &&
        structured.rejected.isEmpty()

    LazyColumn(contentPadding = ListPadding, modifier = modifier, verticalArrangement = Arrangement.spacedBy(1.dp)) {
        item(key = "header") { header() }

        if (isEmpty) {
            item(key = "empty") {
                val later = !ro.ak.sportshub.core.sports.SourceWindow.searches(entry.match, System.currentTimeMillis(), java.time.ZoneId.systemDefault())
                Text(
                    text = if (later) "Sursele se caută doar pentru meciurile live, de azi și de mâine: le vezi aici din ziua dinainte de meci. " +
                        "Poți adăuga și acum un canal de mână cu „+ Canal”." else "Nicio sursă găsită în playlisturile tale. Sursele apar când EPG-ul unui canal conține meciul, " +
                        "când un canal EVENT / PPV are meciul în nume, când un post anunțat are același nume cu un canal al tău " +
                        "(sau e în dicționarul de posturi) ori după regulile de drepturi TV. „? De ce nu are sursă” arată posturile " +
                        "anunțate care lipsesc; poți adăuga și un canal de mână cu „+ Canal”.",
                    fontSize = 14.sp,
                    color = AkColors.TextDim,
                    modifier = Modifier.padding(14.dp),
                )
            }
        }

        @Composable
        fun sourceRow(s: MatchSource<ChannelWithPlaylist>, indented: Boolean = false) {
            val c = s.channel
            val pref = variantState.preferred[c.groupKey]?.let { it.playlistId == c.playlistId && it.name == c.name } == true
            ListRow(
                title = c.name,
                titleSize = 16.sp,
                subtitle = listOfNotNull(c.playlistName, sourceReason(s), if (pref) "varianta preferată" else null).joinToString(" · "),
                selected = c.id == previewId,
                modifier = returnFocus.on("s:" + c.id).then(if (indented) Modifier.padding(start = 14.dp) else Modifier),
                onClick = { onClick(s) },
                onLongClick = { onLongClick(s) },
                trailing = {
                    if (c.id == previewId) Badge(text = "▶ PREVIZUALIZARE", color = AkColors.Accent)
                    s.language?.let { Badge(text = it.uppercase(), color = AkColors.Focus) }
                    VariantQualityBadge(c.playlistId, c.name, c.quality)
                },
            )
        }

        fun family(f: ChannelFamily<MatchSource<ChannelWithPlaylist>>) {
            if (f.members.size > 1) {
                item(key = "h:" + f.key) {
                    Text(
                        text = f.members.first().channel.name,
                        fontSize = 13.sp,
                        color = AkColors.TextDim,
                        maxLines = 1,
                        modifier = Modifier.padding(start = 14.dp, top = 6.dp),
                    )
                }
            }
            items(f.members, key = { "s:" + it.channel.id }) { s ->
                sourceRow(s)
            }
        }

        // 1. Canale principale de difuzare liniare, grupate pe post și țară cu ferestre orare
        if (structured.broadcastStations.isNotEmpty()) {
            item(key = "g:broadcast_stations") {
                GroupHeader("Canale principale de transmisie", structured.broadcastStations.size)
            }
            structured.broadcastStations.forEach { group ->
                val stationKey = group.stationName + ":" + (group.country ?: "")
                item(key = "st_hdr:$stationKey") {
                    StationHeader(group.headerText)
                }
                val variants = group.variants
                if (variants.size == 1) {
                    val s = variants.first()
                    item(key = "s:" + s.channel.id) {
                        sourceRow(s)
                    }
                } else {
                    val first = variants.first()
                    item(key = "s:" + first.channel.id) {
                        sourceRow(first)
                    }
                    val isExpanded = stationKey in expandedStations
                    val remainingCount = variants.size - 1
                    item(key = "st_exp:$stationKey") {
                        ListRow(
                            title = if (isExpanded) "− Ascunde celelalte variante" else "+ Arată încă $remainingCount ${if (remainingCount == 1) "variantă" else "variante"}",
                            titleSize = 14.sp,
                            subtitle = if (isExpanded) null else variants.drop(1).joinToString(", ") { it.channel.name },
                            onClick = {
                                expandedStations = if (isExpanded) expandedStations - stationKey else expandedStations + stationKey
                            },
                            modifier = Modifier.padding(start = 14.dp),
                        )
                    }
                    if (isExpanded) {
                        variants.drop(1).forEach { v ->
                            item(key = "s:" + v.channel.id) {
                                sourceRow(v, indented = true)
                            }
                        }
                    }
                }
            }
        }

        // 2. Transmisii PPV confirmate
        if (structured.confirmedPpv.isNotEmpty()) {
            item(key = "g:ppv_confirmed") {
                GroupHeader("Transmisii PPV confirmate", structured.allConfirmedPpvCount)
            }
            structured.confirmedPpv.forEachIndexed { idx, feed ->
                val slotTitle = feed.slot?.title ?: feed.sources.firstOrNull()?.channel?.name ?: "Eveniment PPV"
                val windowText = feed.broadcastWindow.formatText()
                item(key = "ppv_feed_hdr:$idx:" + (feed.slot?.channelId ?: feed.sources.first().groupKey)) {
                    Text(
                        text = "$slotTitle · $windowText",
                        fontSize = 15.sp,
                        fontFamily = ro.ak.sportshub.ui.theme.AkFonts.Condensed,
                        fontWeight = FontWeight.Bold,
                        color = AkColors.Accent,
                        modifier = Modifier.padding(start = 14.dp, top = 8.dp, bottom = 2.dp),
                    )
                }
                feed.sources.forEach { s ->
                    item(key = "s:" + s.channel.id) {
                        sourceRow(s, indented = true)
                    }
                }
            }
        }

        // 3. Feed-uri și foldere PPV neconfirmate grupate transparent
        if (structured.unconfirmedPpvFolders.isNotEmpty()) {
            item(key = "g:unconfirmed_ppv") {
                GroupHeader("Foldere PPV neconfirmate", structured.unconfirmedPpvFolders.size, dim = true)
            }
            structured.unconfirmedPpvFolders.forEach { folderGroup ->
                val folderKey = folderGroup.folderName + ":" + folderGroup.reason.name
                val isExpanded = folderKey in expandedPpvFolders
                item(key = "folder:$folderKey") {
                    ListRow(
                        title = "📁 ${folderGroup.folderName} (${folderGroup.sources.size} ${if (folderGroup.sources.size == 1) "canal" else "canale"})",
                        titleSize = 15.sp,
                        subtitle = "Motiv asociere: ${folderGroup.reason.label} · Apasă pentru a ${if (isExpanded) "restrânge" else "afișa"}",
                        onClick = {
                            expandedPpvFolders = if (isExpanded) expandedPpvFolders - folderKey else expandedPpvFolders + folderKey
                        },
                        modifier = Modifier.padding(vertical = 2.dp),
                        trailing = {
                            Badge(text = if (isExpanded) "RESTRÂNGE" else "DESCHIDE", color = AkColors.Panel)
                        },
                    )
                }
                if (isExpanded) {
                    folderGroup.sources.forEach { s ->
                        item(key = "s:" + s.channel.id) {
                            sourceRow(s, indented = true)
                        }
                    }
                }
            }
        }

        // 4. Presupuneri (drepturi TV / rețele generice)
        if (structured.guesses.isNotEmpty()) {
            val guessGroups = LanguageGroups.split(structured.guesses, preferred).first
            if (hideGuesses && !showGuesses) {
                item(key = "guesses:toggle") {
                    ListRow(
                        title = "+ Arată ${structured.guesses.size} presupuneri (drepturi TV / rețele generice)",
                        titleSize = 15.sp,
                        subtitle = "Ascunse implicit pentru că există deja surse sigure sau posturi exacte",
                        onClick = { showGuesses = true },
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }
            } else {
                if (hideGuesses) {
                    item(key = "guesses:hide") {
                        ListRow(
                            title = "− Ascunde presupunerile",
                            titleSize = 14.sp,
                            onClick = { showGuesses = false },
                            modifier = Modifier.padding(top = 6.dp),
                        )
                    }
                }
                guessGroups.forEach { (g, list) ->
                    item(key = "g:guess:" + g.name) {
                        GroupHeader("Presupuneri · ${LanguageGroups.label(g, preferred)}", list.size, dim = true)
                    }
                    list.forEach { family(it) }
                }
            }
        }

        // 5. Canalul arată altceva conform EPG
        if (structured.elsewhere.isNotEmpty()) {
            item(key = "g:elsewhere") { GroupHeader("Bifate „nu transmite”", structured.elsewhere.size, dim = true) }
            structured.elsewhere.forEach { family(it) }
        }

        // 6. Respinse manual de tine
        if (structured.rejected.isNotEmpty()) {
            item(key = "g:rejected") { GroupHeader("Respinse de tine (nu e meciul)", structured.rejected.size, dim = true) }
            structured.rejected.forEach { family(it) }
        }

        item(key = "foot") {
            Text(
                text = "Canalele principale sunt grupate pe post și țară cu ferestrele orare de difuzare. Certitudinea primează: întâi EPG și PPV confirmat, apoi posturile principale, folderele PPV neconfirmate și presupunerile" +
                    (if (favorite) " (meci favorit: limbile preferate întâi)." else ".") +
                    " OK: previzualizare în dreapta, încă un OK: tot ecranul. OK lung: e meciul / nu e / alt canal. ◀ ▶: taburile.",
                fontSize = 12.sp,
                color = AkColors.TextDim,
                modifier = Modifier.padding(14.dp),
            )
        }
    }
}

/** Antetul stilizat al unui grup de post de transmisie în formatul strict: Canal [ȚARĂ] · N variante · De la HH:mm (HH:mm–HH:mm). */
@Composable
private fun StationHeader(headerText: String, modifier: Modifier = Modifier) {
    Column(modifier = modifier.fillMaxWidth().padding(start = 8.dp, end = 8.dp, top = 10.dp, bottom = 4.dp)) {
        Text(
            text = headerText,
            fontSize = 16.sp,
            fontFamily = ro.ak.sportshub.ui.theme.AkFonts.Condensed,
            fontWeight = FontWeight.Bold,
            color = AkColors.Accent,
            maxLines = 1,
        )
        androidx.compose.foundation.layout.Box(
            modifier = Modifier
                .padding(top = 2.dp)
                .fillMaxWidth()
                .height(1.dp)
                .background(AkColors.Accent.copy(alpha = 0.4f)),
        )
    }
}

/** Titlul unui grup de limbi: mare, chihlimbar, cu o linie dedesubt, ca grupurile să se vadă de departe. */
@Composable
private fun GroupHeader(title: String, count: Int, dim: Boolean = false) {
    Column(modifier = Modifier.fillMaxWidth().padding(start = 8.dp, end = 8.dp, top = 14.dp, bottom = 4.dp)) {
        Row(verticalAlignment = androidx.compose.ui.Alignment.Bottom) {
            Text(
                text = title,
                fontSize = 20.sp,
                fontFamily = ro.ak.sportshub.ui.theme.AkFonts.Condensed,
                fontWeight = FontWeight.Bold,
                color = if (dim) AkColors.TextDim else AkColors.Accent,
                maxLines = 1,
                modifier = Modifier.weight(1f, fill = false),
            )
            Text(
                text = "  " + count + (if (count == 1) " canal" else " canale"),
                fontSize = 14.sp,
                color = AkColors.TextDim,
            )
        }
        androidx.compose.foundation.layout.Box(
            modifier = Modifier
                .padding(top = 3.dp)
                .fillMaxWidth()
                .height(2.dp)
                .background(if (dim) AkColors.TextDim.copy(alpha = 0.3f) else AkColors.Accent.copy(alpha = 0.5f)),
        )
    }
}

/** De ce e sursa aici: „Sigur (EPG)”, „Probabil (post anunțat): Sky Sports Main Event”, „EPG-ul arată altceva: Snooker”. */
private fun sourceReason(s: MatchSource<*>): String = when {
    s.rejected -> "respinsă de tine"
    s.confidence == Confidence.ELSEWHERE && s.airing == Verdict.NOT_AIRING_NOTE -> "Nesigur: " + Verdict.NOT_AIRING_NOTE
    s.confidence == Confidence.ELSEWHERE -> "EPG-ul arată altceva" + (s.airing?.let { ": $it" } ?: "") + (s.station?.let { " (anunțat: $it)" } ?: "")
    else -> s.confidence.label + (s.station?.let { ": $it" } ?: "")
}

/**
 * Previzualizarea unei surse, în dreapta listei: același player (un singur stream, permisul playlistului), mic.
 * Nu ia focusul: OK pe aceeași sursă din listă o trece pe tot ecranul, OK lung deschide alegerile ei.
 */
@Composable
private fun SourcePreviewPane(
    source: MatchSource<ChannelWithPlaylist>?,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (source == null) {
            SectionLabel("Previzualizare")
            Text(
                text = "OK pe o sursă o pornește aici, mică: vezi dacă merge, ce e pe ea și ce rezoluție are (se notează singură " +
                    "pe etichetă). Încă un OK pe aceeași sursă: pe tot ecranul. OK lung: e meciul / nu e / alt canal în " +
                    "stream. Un singur stream odată (o conexiune pe playlist).",
                fontSize = 14.sp,
                color = AkColors.TextDim,
                modifier = Modifier.padding(horizontal = 4.dp),
            )
            return@Column
        }
        val c = source.channel
        ro.ak.sportshub.player.VideoPreview(channelId = c.id)
        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(text = c.name, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, modifier = Modifier.weight(1f))
            VariantQualityBadge(c.playlistId, c.name, c.quality)
        }
        Text(text = listOfNotNull(c.playlistName, sourceReason(source)).joinToString(" · "), fontSize = 13.sp, color = AkColors.TextDim, maxLines = 2)
        Text(
            text = "OK din nou: pe tot ecranul · OK lung: e meciul / nu e / alt canal · Back: oprește",
            fontSize = 13.sp,
            color = AkColors.Accent,
        )
    }
}

/** Alegerile unei surse (OK lung pe ea): tot ecranul, previzualizare, e meciul, nu e, alt canal în stream. */
@Composable
private fun SourceActions(
    match: ro.ak.sportshub.core.sports.Match,
    source: MatchSource<ChannelWithPlaylist>,
    previewing: Boolean,
    onDismiss: () -> Unit,
    onFull: () -> Unit,
    onPreview: () -> Unit,
) {
    val container = appContainer()
    val suspect by container.suspectChannels.keys.collectAsStateWithLifecycle()
    val c = source.channel
    val verdict = when {
        source.rejected -> Verdict.REJECTED
        source.confidence == Confidence.ELSEWHERE && source.airing == Verdict.NOT_AIRING_NOTE -> Verdict.NOT_AIRING
        source.confidence == Confidence.CONFIRMED -> Verdict.CONFIRMED
        else -> null
    }
    val isSuspect = ro.ak.sportshub.data.CorrectionKey(c.playlistId, c.name) in suspect
    // C3: de ce e aici sursa (emisiunea EPG, postul anunțat, regula) și cum a mers la redare (C1), din baza locală.
    val why by androidx.compose.runtime.produceState(emptyList<String>(), match.id, source) {
        value = runCatching { container.sports.explainSource(match, source) }.getOrDefault(emptyList())
    }
    val decide = { v: Verdict? -> container.sports.decide(match, source.groupKey, v, source) }
    val actions = buildList<Pair<String, () -> Unit>> {
        add("▶ Pe tot ecranul" to onFull)
        add((if (previewing) "■ Oprește previzualizarea" else "Previzualizează în dreapta") to onPreview)
        add(((if (verdict == Verdict.CONFIRMED) "✓ " else "") + "E meciul") to { decide(Verdict.CONFIRMED); onDismiss() })
        add(((if (verdict == Verdict.REJECTED) "✓ " else "") + "Nu e meciul (ține minte)") to { decide(Verdict.REJECTED); onDismiss() })
        add(((if (verdict == Verdict.NOT_AIRING) "✓ " else "") + "Canalul e bun, dar nu transmite meciul") to { decide(Verdict.NOT_AIRING); onDismiss() })
        if (verdict != null) add("Anulează alegerea" to { decide(null); onDismiss() })
        add((if (isSuspect) "✓ Canal greșit: alt canal în stream (scoate eticheta)" else "Canal greșit: alt canal în stream (eroare IPTV)") to {
            container.suspectChannels.toggle(c.playlistId, c.name)
            onDismiss()
        })
    }
    ChoiceDialog(
        title = c.name,
        options = actions.map { it.first },
        selectedIndex = 0,
        onDismiss = onDismiss,
        onSelect = { i -> actions[i].second() },
        details = why,
        hint = when (source.origin) {
            Confidence.STATION, Confidence.STATION_GENERIC, Confidence.ELSEWHERE -> "„E meciul” / „Nu e” leagă (sau nu) postul anunțat de canalul ăsta și la meciurile viitoare."
            Confidence.RIGHTS, Confidence.DEDICATED, Confidence.LEARNED, Confidence.CONFIRMED ->
                "Alegerea se ține minte pentru meciurile din ${match.competition ?: "aceeași competiție"}."
            Confidence.EPG -> "Alegerea e doar pentru meciul ăsta (EPG-ul canalului l-a arătat)."
            Confidence.EVENT -> "Alegerea e doar pentru meciul ăsta (numele canalului EVENT / PPV îl arată)."
        } + " „Nu transmite meciul”: doar pentru meciul ăsta, rămâne sursă cu eticheta „nesigur”, fără să învețe nimic." +
            " „Canal greșit”: furnizorul IPTV dă alt canal sub numele ăsta; rămâne sursă, cu eticheta „canal posibil greșit”" +
            " (și după actualizarea playlistului), pe care o scoți tot de aici când își revine.",
    )
}
