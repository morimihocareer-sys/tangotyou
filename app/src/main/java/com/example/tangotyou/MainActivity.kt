package com.example.tangotyou

import android.content.Context
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.example.tangotyou.ui.theme.TangoTyouTheme
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Random

private const val MAX_DECK_FILES = 10
private const val MAX_CARDS_PER_DECK = 50

private const val MAX_FILE_NAME_LENGTH = 20
private const val MAX_WORD_LENGTH = 50
private const val MAX_MEANING_LENGTH = 100
private const val MAX_MEMO_LENGTH = 100

private val IconVividBlue = Color(0xFF1259FF)
private val IconDeepBlue = Color(0xFF0A43CC)

enum class CardStatus(val label: String) {
    LEARNED("定着"),
    UNLEARNED("未定着"),
    WEAK("要復習");

    companion object {
        fun fromStorage(raw: String?, legacyLearned: Boolean? = null): CardStatus {
            return when (raw) {
                LEARNED.name -> LEARNED
                UNLEARNED.name -> UNLEARNED
                WEAK.name -> WEAK
                else -> if (legacyLearned == true) LEARNED else UNLEARNED
            }
        }
    }
}

private enum class StudyOrder(val label: String) {
    REGISTERED("登録順"),
    RANDOM("ランダム")
}

private data class StudySelection(
    val allCards: Boolean = false,
    val statuses: Set<CardStatus> = emptySet(),
    val order: StudyOrder = StudyOrder.REGISTERED,
    val sessionSeed: Int = 0
) {
    fun title(): String {
        val targetLabel = if (allCards) {
            "全単語"
        } else if (statuses.isEmpty()) {
            "未選択"
        } else {
            statuses.joinToString("・") { it.label }
        }
        return "$targetLabel（${order.label}）"
    }
}

data class FlashCard(
    val term: String,
    val meaning: String,
    val status: CardStatus = CardStatus.UNLEARNED,
    val selectedStatuses: Set<CardStatus> = setOf(status)
)

data class DeckFile(
    val fileName: String,
    val title: String,
    val cards: List<FlashCard>
)

private data class SavedStudySession(
    val deckFileName: String,
    val deckTitle: String,
    val selection: StudySelection,
    val cards: List<FlashCard>,
    val currentIndex: Int,
    val isAnswerShown: Boolean,
    val memos: Map<Int, String>
)

private enum class AppScreen {
    Start,
    Menu,
    DeckDetail,
    Study
}

private const val DECK_PREFIX = "deck_"
private const val DECK_SUFFIX = ".json"
private const val LEGACY_SAMPLE_FILE = "deck_sample_it.json"
private const val STUDY_SESSION_FILE = "study_session_state.json"

private fun saveDeckToStorage(context: Context, deck: DeckFile) {
    val cardsArray = JSONArray()
    deck.cards.take(MAX_CARDS_PER_DECK).forEach { card ->
        val effectiveStatuses = if (card.selectedStatuses.isNotEmpty()) {
            card.selectedStatuses
        } else {
            setOf(card.status)
        }
        val statusesArray = JSONArray().apply {
            CardStatus.entries.forEach { st ->
                if (st in effectiveStatuses) put(st.name)
            }
        }
        val obj = JSONObject().apply {
            put("term", card.term)
            put("meaning", card.meaning)
            put("status", card.status.name)
            put("statuses", statusesArray)
        }
        cardsArray.put(obj)
    }
    val root = JSONObject().apply {
        put("title", deck.title)
        put("cards", cardsArray)
    }
    val file = File(context.filesDir, deck.fileName)
    file.writeText(root.toString(), Charsets.UTF_8)
}

private fun deleteDeckFromStorage(context: Context, fileName: String) {
    val file = File(context.filesDir, fileName)
    if (file.exists()) {
        file.delete()
    }
}

private fun parseDeckFile(file: File): DeckFile? {
    return try {
        val raw = file.readText(Charsets.UTF_8)
        val root = JSONObject(raw)
        val title = root.optString("title", file.nameWithoutExtension.removePrefix(DECK_PREFIX))
            .ifBlank { "無題の単語帳" }
            .take(MAX_FILE_NAME_LENGTH)
        val cardsArray = root.optJSONArray("cards") ?: JSONArray()
        val cards = mutableListOf<FlashCard>()
        val limit = minOf(cardsArray.length(), MAX_CARDS_PER_DECK)
        for (i in 0 until limit) {
            val obj = cardsArray.optJSONObject(i) ?: continue
            val term = obj.optString("term", "").take(MAX_WORD_LENGTH)
            val meaning = obj.optString("meaning", "").take(MAX_MEANING_LENGTH)
            val rawStatus = if (obj.has("status")) obj.optString("status") else null
            val legacyLearned = if (obj.has("isLearned")) obj.optBoolean("isLearned") else null
            val status = CardStatus.fromStorage(rawStatus, legacyLearned)

            val parsedSet = mutableSetOf<CardStatus>()
            val statusesJson = obj.optJSONArray("statuses")
            if (statusesJson != null) {
                for (j in 0 until statusesJson.length()) {
                    val sName = statusesJson.optString(j, "")
                    CardStatus.entries.find { it.name == sName }?.let { parsedSet.add(it) }
                }
            }
            if (parsedSet.isEmpty()) {
                parsedSet.add(status)
            }

            if (term.isNotBlank() && meaning.isNotBlank()) {
                cards.add(
                    FlashCard(
                        term = term,
                        meaning = meaning,
                        status = status,
                        selectedStatuses = parsedSet
                    )
                )
            }
        }
        DeckFile(fileName = file.name, title = title, cards = cards)
    } catch (_: Exception) {
        null
    }
}

private fun loadAllDecksFromStorage(context: Context): List<DeckFile> {
    val legacyFile = File(context.filesDir, LEGACY_SAMPLE_FILE)
    if (legacyFile.exists()) {
        legacyFile.delete()
    }

    val existingFiles = context.filesDir.listFiles { file ->
        file.isFile && file.name.startsWith(DECK_PREFIX) && file.name.endsWith(DECK_SUFFIX)
    }?.sortedBy { it.name }.orEmpty()

    return existingFiles.mapNotNull { parseDeckFile(it) }.take(MAX_DECK_FILES)
}

private fun saveStudySessionToStorage(context: Context, session: SavedStudySession) {
    try {
        val statusesArr = JSONArray().apply {
            CardStatus.entries.forEach { st ->
                if (st in session.selection.statuses) put(st.name)
            }
        }
        val selectionObj = JSONObject().apply {
            put("allCards", session.selection.allCards)
            put("statuses", statusesArr)
            put("order", session.selection.order.name)
            put("sessionSeed", session.selection.sessionSeed)
        }
        val cardsArr = JSONArray().apply {
            session.cards.forEach { card ->
                val cardStatusesArr = JSONArray().apply {
                    CardStatus.entries.forEach { st ->
                        if (st in card.effectiveStatuses()) put(st.name)
                    }
                }
                put(
                    JSONObject().apply {
                        put("term", card.term)
                        put("meaning", card.meaning)
                        put("status", card.status.name)
                        put("statuses", cardStatusesArr)
                    }
                )
            }
        }
        val memosArr = JSONArray().apply {
            session.memos.forEach { (idx, text) ->
                if (text.isNotBlank()) {
                    put(
                        JSONObject().apply {
                            put("index", idx)
                            put("text", text.take(MAX_MEMO_LENGTH))
                        }
                    )
                }
            }
        }
        val root = JSONObject().apply {
            put("deckFileName", session.deckFileName)
            put("deckTitle", session.deckTitle)
            put("selection", selectionObj)
            put("cards", cardsArr)
            put("currentIndex", session.currentIndex)
            put("isAnswerShown", session.isAnswerShown)
            put("memos", memosArr)
        }
        File(context.filesDir, STUDY_SESSION_FILE).writeText(root.toString(), Charsets.UTF_8)
    } catch (_: Exception) {
    }
}

private fun clearStudySessionFromStorage(context: Context) {
    val file = File(context.filesDir, STUDY_SESSION_FILE)
    if (file.exists()) {
        file.delete()
    }
}

private fun loadSavedStudySession(context: Context): SavedStudySession? {
    val file = File(context.filesDir, STUDY_SESSION_FILE)
    if (!file.exists()) return null
    return try {
        val root = JSONObject(file.readText(Charsets.UTF_8))
        val deckFileName = root.optString("deckFileName", "")
        val deckTitle = root.optString("deckTitle", "単語帳").take(MAX_FILE_NAME_LENGTH)
        val selectionObj = root.optJSONObject("selection") ?: return null
        val allCards = selectionObj.optBoolean("allCards", false)
        val statuses = mutableSetOf<CardStatus>()
        val statusesArr = selectionObj.optJSONArray("statuses")
        if (statusesArr != null) {
            for (i in 0 until statusesArr.length()) {
                val sName = statusesArr.optString(i, "")
                CardStatus.entries.find { it.name == sName }?.let { statuses.add(it) }
            }
        }
        val orderName = selectionObj.optString("order", StudyOrder.REGISTERED.name)
        val order = StudyOrder.entries.find { it.name == orderName } ?: StudyOrder.REGISTERED
        val seed = selectionObj.optInt("sessionSeed", 0)
        val selection = StudySelection(
            allCards = allCards,
            statuses = statuses,
            order = order,
            sessionSeed = seed
        )

        val cardsArr = root.optJSONArray("cards") ?: JSONArray()
        val cards = mutableListOf<FlashCard>()
        for (i in 0 until cardsArr.length()) {
            val cObj = cardsArr.optJSONObject(i) ?: continue
            val term = cObj.optString("term", "").take(MAX_WORD_LENGTH)
            val meaning = cObj.optString("meaning", "").take(MAX_MEANING_LENGTH)
            val status = CardStatus.fromStorage(cObj.optString("status", null))
            val cStatuses = mutableSetOf<CardStatus>()
            val cStatusesArr = cObj.optJSONArray("statuses")
            if (cStatusesArr != null) {
                for (j in 0 until cStatusesArr.length()) {
                    val sName = cStatusesArr.optString(j, "")
                    CardStatus.entries.find { it.name == sName }?.let { cStatuses.add(it) }
                }
            }
            if (cStatuses.isEmpty()) cStatuses.add(status)
            if (term.isNotBlank() && meaning.isNotBlank()) {
                cards.add(
                    FlashCard(
                        term = term,
                        meaning = meaning,
                        status = status,
                        selectedStatuses = cStatuses
                    )
                )
            }
        }

        if (deckFileName.isBlank() || cards.isEmpty()) return null

        val currentIndex = root.optInt("currentIndex", 0).coerceIn(0, cards.lastIndex)
        val isAnswerShown = root.optBoolean("isAnswerShown", false)

        val memosMap = mutableMapOf<Int, String>()
        val memosArr = root.optJSONArray("memos")
        if (memosArr != null) {
            for (i in 0 until memosArr.length()) {
                val mObj = memosArr.optJSONObject(i) ?: continue
                val mIdx = mObj.optInt("index", -1)
                val mText = mObj.optString("text", "").take(MAX_MEMO_LENGTH)
                if (mIdx >= 0 && mText.isNotBlank()) {
                    memosMap[mIdx] = mText
                }
            }
        }

        SavedStudySession(
            deckFileName = deckFileName,
            deckTitle = deckTitle,
            selection = selection,
            cards = cards,
            currentIndex = currentIndex,
            isAnswerShown = isAnswerShown,
            memos = memosMap
        )
    } catch (_: Exception) {
        null
    }
}

private fun createNewDeckFile(context: Context, title: String): DeckFile {
    val cleanTitle = title.trim().take(MAX_FILE_NAME_LENGTH).ifBlank { "新しい単語帳" }
    val safeSlug = cleanTitle
        .lowercase()
        .replace(Regex("[^a-z0-9]+"), "_")
        .trim('_')
        .ifBlank { "deck" }
        .take(16)
    val fileName = "$DECK_PREFIX${safeSlug}_${System.currentTimeMillis()}$DECK_SUFFIX"
    val newDeck = DeckFile(
        fileName = fileName,
        title = cleanTitle,
        cards = emptyList()
    )
    saveDeckToStorage(context, newDeck)
    return newDeck
}

private fun FlashCard.effectiveStatuses(): Set<CardStatus> {
    return if (selectedStatuses.isNotEmpty()) selectedStatuses else setOf(status)
}

private fun FlashCard.matchesFilter(filterStatuses: Set<CardStatus>): Boolean {
    if (filterStatuses.isEmpty()) return false
    return effectiveStatuses().any { it in filterStatuses }
}

private fun FlashCard.statusSummaryLabel(): String {
    val list = CardStatus.entries.filter { it in effectiveStatuses() }
    return if (list.isEmpty()) status.label else list.joinToString("・") { it.label }
}

private fun buildStudyCards(sourceCards: List<FlashCard>, selection: StudySelection): List<FlashCard> {
    val filtered = if (selection.allCards) {
        sourceCards
    } else if (selection.statuses.isEmpty()) {
        emptyList()
    } else {
        sourceCards.filter { it.matchesFilter(selection.statuses) }
    }

    return when (selection.order) {
        StudyOrder.REGISTERED -> filtered
        StudyOrder.RANDOM -> filtered.shuffled(Random(selection.sessionSeed.toLong()))
    }
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            TangoTyouTheme {
                Scaffold(modifier = Modifier.fillMaxSize()) { innerPadding ->
                    FlashCardApp(
                        modifier = Modifier.padding(innerPadding)
                    )
                }
            }
        }
    }
}

@Composable
private fun TitleButterflyMark(
    modifier: Modifier = Modifier,
    tint: Color = Color.White
) {
    Canvas(modifier = modifier.size(104.dp)) {
        val w = size.width
        val h = size.height

        val leftUpperWing = Path().apply {
            moveTo(w * 0.45f, h * 0.50f)
            cubicTo(w * 0.22f, h * 0.16f, w * 0.02f, h * 0.26f, w * 0.12f, h * 0.52f)
            cubicTo(w * 0.18f, h * 0.64f, w * 0.35f, h * 0.59f, w * 0.45f, h * 0.53f)
            close()
        }
        val leftLowerWing = Path().apply {
            moveTo(w * 0.45f, h * 0.54f)
            cubicTo(w * 0.22f, h * 0.60f, w * 0.15f, h * 0.82f, w * 0.30f, h * 0.86f)
            cubicTo(w * 0.40f, h * 0.88f, w * 0.44f, h * 0.70f, w * 0.45f, h * 0.56f)
            close()
        }
        val rightUpperWing = Path().apply {
            moveTo(w * 0.49f, h * 0.50f)
            cubicTo(w * 0.72f, h * 0.16f, w * 0.92f, h * 0.26f, w * 0.82f, h * 0.52f)
            cubicTo(w * 0.76f, h * 0.64f, w * 0.59f, h * 0.59f, w * 0.49f, h * 0.53f)
            close()
        }
        val rightLowerWing = Path().apply {
            moveTo(w * 0.49f, h * 0.54f)
            cubicTo(w * 0.72f, h * 0.60f, w * 0.79f, h * 0.82f, w * 0.64f, h * 0.86f)
            cubicTo(w * 0.54f, h * 0.88f, w * 0.50f, h * 0.70f, w * 0.49f, h * 0.56f)
            close()
        }

        drawPath(leftUpperWing, color = tint)
        drawPath(leftLowerWing, color = tint)
        drawPath(rightUpperWing, color = tint)
        drawPath(rightLowerWing, color = tint)

        drawLine(
            color = tint,
            start = Offset(w * 0.47f, h * 0.49f),
            end = Offset(w * 0.36f, h * 0.31f),
            strokeWidth = w * 0.036f,
            cap = StrokeCap.Round
        )
        drawLine(
            color = tint,
            start = Offset(w * 0.48f, h * 0.49f),
            end = Offset(w * 0.59f, h * 0.31f),
            strokeWidth = w * 0.036f,
            cap = StrokeCap.Round
        )

        drawLine(
            color = tint,
            start = Offset(w * 0.82f, h * 0.23f),
            end = Offset(w * 0.90f, h * 0.11f),
            strokeWidth = w * 0.052f,
            cap = StrokeCap.Round
        )
        drawLine(
            color = tint,
            start = Offset(w * 0.91f, h * 0.30f),
            end = Offset(w * 0.98f, h * 0.20f),
            strokeWidth = w * 0.052f,
            cap = StrokeCap.Round
        )
    }
}

@Composable
fun FlashCardApp(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val decksState = remember { mutableStateOf(loadAllDecksFromStorage(context)) }
    val decks = decksState.value

    var savedSession by remember { mutableStateOf(loadSavedStudySession(context)) }
    var selectedFileName by remember {
        mutableStateOf(savedSession?.deckFileName ?: decks.firstOrNull()?.fileName)
    }
    var currentScreen by remember { mutableStateOf(AppScreen.Start) }

    var selectedStatuses by remember { mutableStateOf(setOf(CardStatus.WEAK)) }
    var selectedOrder by remember { mutableStateOf(StudyOrder.REGISTERED) }
    var finishReviewStatuses by remember { mutableStateOf(setOf(CardStatus.WEAK)) }
    var sessionCounter by remember { mutableIntStateOf(0) }
    var activeStudySelection by remember { mutableStateOf(StudySelection(allCards = true)) }
    var sessionCards by remember { mutableStateOf<List<FlashCard>>(emptyList()) }
    val sessionMemos = remember { mutableStateMapOf<Int, String>() }

    var currentIndex by remember { mutableIntStateOf(0) }
    var isAnswerShown by remember { mutableStateOf(false) }
    var isFinished by remember { mutableStateOf(false) }
    var memoDialogIndex by remember { mutableStateOf<Int?>(null) }

    var showCreateDeckDialog by remember { mutableStateOf(false) }
    var editingDeckFileName by remember { mutableStateOf<String?>(null) }
    var deletingDeckFileName by remember { mutableStateOf<String?>(null) }

    var showAddCardDialog by remember { mutableStateOf(false) }
    var editingCardIndex by remember { mutableStateOf<Int?>(null) }
    var editingStudyCard by remember { mutableStateOf<FlashCard?>(null) }
    var deletingCardIndex by remember { mutableStateOf<Int?>(null) }
    var limitMessage by remember { mutableStateOf<String?>(null) }

    val activeDeck = decks.find { it.fileName == selectedFileName } ?: decks.firstOrNull()
    val allCards = activeDeck?.cards.orEmpty()
    val isDeckLimitReached = decks.size >= MAX_DECK_FILES
    val isCardLimitReached = allCards.size >= MAX_CARDS_PER_DECK

    fun buildCurrentSavedSession(): SavedStudySession? {
        val deck = activeDeck ?: return null
        if (currentScreen != AppScreen.Study || isFinished || sessionCards.isEmpty()) return null
        val safeIdx = currentIndex.coerceIn(0, sessionCards.lastIndex)
        return SavedStudySession(
            deckFileName = deck.fileName,
            deckTitle = deck.title,
            selection = activeStudySelection,
            cards = sessionCards,
            currentIndex = safeIdx,
            isAnswerShown = isAnswerShown,
            memos = sessionMemos.toMap()
        )
    }

    fun persistCurrentStudyProgress() {
        val session = buildCurrentSavedSession() ?: return
        saveStudySessionToStorage(context, session)
        savedSession = session
    }

    LaunchedEffect(
        currentScreen,
        isFinished,
        sessionCards,
        currentIndex,
        isAnswerShown,
        sessionMemos.size
    ) {
        if (currentScreen == AppScreen.Study) {
            if (isFinished || sessionCards.isEmpty()) {
                clearStudySessionFromStorage(context)
                savedSession = null
            } else {
                persistCurrentStudyProgress()
            }
        }
    }

    fun latestCardFor(target: FlashCard): FlashCard {
        return allCards.find { it.term == target.term && it.meaning == target.meaning } ?: target
    }

    fun updateActiveDeckCards(newCards: List<FlashCard>) {
        val currentDeck = activeDeck ?: return
        val cappedCards = newCards.take(MAX_CARDS_PER_DECK)
        val updatedDecks = decks.map { deck ->
            if (deck.fileName == currentDeck.fileName) {
                val updatedDeck = deck.copy(cards = cappedCards)
                saveDeckToStorage(context, updatedDeck)
                updatedDeck
            } else {
                deck
            }
        }
        decksState.value = updatedDecks
    }

    fun reorderCard(fromIndex: Int, toIndex: Int): Int {
        if (fromIndex !in allCards.indices || toIndex !in allCards.indices || fromIndex == toIndex) {
            return fromIndex
        }
        val mutable = allCards.toMutableList()
        val target = mutable.removeAt(fromIndex)
        mutable.add(toIndex, target)
        updateActiveDeckCards(mutable)
        return toIndex
    }

    fun updateDeckTitle(targetFileName: String, newTitle: String) {
        val cleanTitle = newTitle.trim().take(MAX_FILE_NAME_LENGTH).ifBlank { return }
        val updatedDecks = decks.map { deck ->
            if (deck.fileName == targetFileName) {
                val updatedDeck = deck.copy(title = cleanTitle)
                saveDeckToStorage(context, updatedDeck)
                updatedDeck
            } else {
                deck
            }
        }
        decksState.value = updatedDecks
    }

    fun openDeck(fileName: String) {
        selectedFileName = fileName
        currentScreen = AppScreen.DeckDetail
    }

    fun startStudy(allCardsMode: Boolean, statuses: Set<CardStatus>, order: StudyOrder) {
        sessionCounter += 1
        val selection = StudySelection(
            allCards = allCardsMode,
            statuses = statuses,
            order = order,
            sessionSeed = sessionCounter
        )
        val builtCards = buildStudyCards(allCards, selection)
        activeStudySelection = selection
        sessionCards = builtCards
        sessionMemos.clear()
        currentIndex = 0
        isAnswerShown = false
        isFinished = false
        memoDialogIndex = null
        editingStudyCard = null
        currentScreen = AppScreen.Study

        if (builtCards.isNotEmpty() && activeDeck != null) {
            val newSession = SavedStudySession(
                deckFileName = activeDeck.fileName,
                deckTitle = activeDeck.title,
                selection = selection,
                cards = builtCards,
                currentIndex = 0,
                isAnswerShown = false,
                memos = emptyMap()
            )
            saveStudySessionToStorage(context, newSession)
            savedSession = newSession
        } else {
            clearStudySessionFromStorage(context)
            savedSession = null
        }
    }

    fun resumeSavedSession(saved: SavedStudySession) {
        selectedFileName = saved.deckFileName
        activeStudySelection = saved.selection
        sessionCards = saved.cards
        sessionMemos.clear()
        saved.memos.forEach { (idx, text) ->
            if (idx in saved.cards.indices && text.isNotBlank()) {
                sessionMemos[idx] = text.take(MAX_MEMO_LENGTH)
            }
        }
        currentIndex = saved.currentIndex.coerceIn(0, (saved.cards.size - 1).coerceAtLeast(0))
        isAnswerShown = saved.isAnswerShown
        isFinished = false
        memoDialogIndex = null
        editingStudyCard = null
        currentScreen = AppScreen.Study
    }

    fun startFromBeginning() {
        clearStudySessionFromStorage(context)
        savedSession = null
        currentScreen = AppScreen.Menu
    }

    fun restartCurrentStudy() {
        clearStudySessionFromStorage(context)
        savedSession = null
        sessionCounter += 1
        val selection = activeStudySelection.copy(sessionSeed = sessionCounter)
        val builtCards = buildStudyCards(allCards, selection)
        activeStudySelection = selection
        sessionCards = builtCards
        sessionMemos.clear()
        currentIndex = 0
        isAnswerShown = false
        isFinished = false
        memoDialogIndex = null
        editingStudyCard = null

        if (builtCards.isNotEmpty() && activeDeck != null) {
            val restarted = SavedStudySession(
                deckFileName = activeDeck.fileName,
                deckTitle = activeDeck.title,
                selection = selection,
                cards = builtCards,
                currentIndex = 0,
                isAnswerShown = false,
                memos = emptyMap()
            )
            saveStudySessionToStorage(context, restarted)
            savedSession = restarted
        }
    }

    fun moveToPreviousStudyCard() {
        val safeIndex = currentIndex.coerceIn(0, (sessionCards.size - 1).coerceAtLeast(0))
        if (safeIndex > 0) {
            currentIndex = safeIndex - 1
            isAnswerShown = false
            isFinished = false
            persistCurrentStudyProgress()
        }
    }

    fun moveToNextStudyCard() {
        val safeIndex = currentIndex.coerceIn(0, (sessionCards.size - 1).coerceAtLeast(0))
        if (safeIndex + 1 < sessionCards.size) {
            currentIndex = safeIndex + 1
            isAnswerShown = false
            persistCurrentStudyProgress()
        } else {
            val initialReviewSet = CardStatus.entries.filter { st ->
                allCards.any { st in it.effectiveStatuses() }
            }.let { available ->
                when {
                    CardStatus.WEAK in available -> setOf(CardStatus.WEAK)
                    CardStatus.UNLEARNED in available -> setOf(CardStatus.UNLEARNED)
                    available.isNotEmpty() -> setOf(available.first())
                    else -> emptySet()
                }
            }
            finishReviewStatuses = initialReviewSet
            isFinished = true
            clearStudySessionFromStorage(context)
            savedSession = null
        }
    }

    fun toggleCardStatus(targetCard: FlashCard, toggledStatus: CardStatus) {
        val updatedCards = allCards.map { item ->
            if (item.term == targetCard.term && item.meaning == targetCard.meaning) {
                val currentSet = item.effectiveStatuses()
                val nextSet = if (toggledStatus in currentSet) {
                    if (currentSet.size > 1) currentSet - toggledStatus else currentSet
                } else {
                    currentSet + toggledStatus
                }
                val primaryStatus = nextSet.firstOrNull() ?: toggledStatus
                item.copy(status = primaryStatus, selectedStatuses = nextSet)
            } else {
                item
            }
        }
        updateActiveDeckCards(updatedCards)
    }

    val activeMemoIdx = memoDialogIndex
    val activeMemoCard = activeMemoIdx?.let { idx -> sessionCards.getOrNull(idx)?.let { latestCardFor(it) } }
    if (activeMemoIdx != null && activeMemoCard != null) {
        StudyMemoDialog(
            card = activeMemoCard,
            isAnswerShown = isAnswerShown,
            initialMemo = sessionMemos[activeMemoIdx].orEmpty(),
            onDismiss = { memoDialogIndex = null },
            onSave = { memoText ->
                val trimmed = memoText.trimEnd()
                if (trimmed.isEmpty()) {
                    sessionMemos.remove(activeMemoIdx)
                } else {
                    sessionMemos[activeMemoIdx] = trimmed.take(MAX_MEMO_LENGTH)
                }
                memoDialogIndex = null
                persistCurrentStudyProgress()
            }
        )
    }

    val studyEditTarget = editingStudyCard
    if (studyEditTarget != null) {
        val resolvedStudyCard = latestCardFor(studyEditTarget)
        val deckIndex = allCards.indexOfFirst {
            it.term == resolvedStudyCard.term && it.meaning == resolvedStudyCard.meaning
        }
        val activeSessionIdx = currentIndex.coerceIn(0, (sessionCards.size - 1).coerceAtLeast(0))

        EditCardDialog(
            initialCard = resolvedStudyCard,
            currentIndex = if (deckIndex >= 0) deckIndex else activeSessionIdx,
            totalCount = if (deckIndex >= 0) allCards.size else sessionCards.size,
            onMoveUp = {},
            onMoveDown = {},
            showReorderButtons = false,
            onDismiss = { editingStudyCard = null },
            onSave = { newTerm, newMeaning, newStatusSet ->
                val cleanTerm = newTerm.trim().take(MAX_WORD_LENGTH)
                val cleanMeaning = newMeaning.trim().take(MAX_MEANING_LENGTH)
                val primaryStatus = newStatusSet.firstOrNull() ?: CardStatus.UNLEARNED
                val updatedCard = resolvedStudyCard.copy(
                    term = cleanTerm,
                    meaning = cleanMeaning,
                    status = primaryStatus,
                    selectedStatuses = newStatusSet
                )

                if (deckIndex >= 0) {
                    val updatedCards = allCards.mapIndexed { idx, card ->
                        if (idx == deckIndex) updatedCard else card
                    }
                    updateActiveDeckCards(updatedCards)
                }

                if (activeSessionIdx in sessionCards.indices) {
                    sessionCards = sessionCards.mapIndexed { idx, card ->
                        if (idx == activeSessionIdx) updatedCard else card
                    }
                }

                editingStudyCard = null
                persistCurrentStudyProgress()
            }
        )
    }

    if (limitMessage != null) {
        AlertDialog(
            onDismissRequest = { limitMessage = null },
            title = { Text("作成上限のお知らせ") },
            text = {
                Box(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    Text(limitMessage.orEmpty())
                }
            },
            confirmButton = {
                Button(onClick = { limitMessage = null }) {
                    Text("OK")
                }
            }
        )
    }

    if (showCreateDeckDialog) {
        CreateDeckDialog(
            onDismiss = { showCreateDeckDialog = false },
            onCreate = { deckTitle ->
                if (decks.size >= MAX_DECK_FILES) {
                    showCreateDeckDialog = false
                    limitMessage = "ファイルは最大${MAX_DECK_FILES}件まで作成できます。不要なファイルを削除してから作成してください。"
                } else {
                    val created = createNewDeckFile(context, deckTitle)
                    decksState.value = decks + created
                    selectedFileName = created.fileName
                    showCreateDeckDialog = false
                    currentScreen = AppScreen.DeckDetail
                }
            }
        )
    }

    val editDeckName = editingDeckFileName
    val deckBeingEdited = decks.find { it.fileName == editDeckName }
    if (editDeckName != null && deckBeingEdited != null) {
        DeckFileEditDialog(
            deck = deckBeingEdited,
            onDismiss = { editingDeckFileName = null },
            onSaveTitle = { newTitle ->
                updateDeckTitle(editDeckName, newTitle)
                editingDeckFileName = null
            },
            onDeleteDeck = {
                editingDeckFileName = null
                deletingDeckFileName = editDeckName
            }
        )
    }

    val deleteDeckName = deletingDeckFileName
    val deckBeingDeleted = decks.find { it.fileName == deleteDeckName }
    if (deleteDeckName != null && deckBeingDeleted != null) {
        AlertDialog(
            onDismissRequest = { deletingDeckFileName = null },
            title = { Text("ファイルを削除") },
            text = { Text("「${deckBeingDeleted.title}」を削除しますか？中の単語もすべて消去されます。") },
            confirmButton = {
                Button(
                    onClick = {
                        deleteDeckFromStorage(context, deleteDeckName)
                        val remaining = decks.filterNot { it.fileName == deleteDeckName }
                        decksState.value = remaining
                        if (selectedFileName == deleteDeckName) {
                            selectedFileName = remaining.firstOrNull()?.fileName
                        }
                        deletingDeckFileName = null
                    }
                ) {
                    Text("削除")
                }
            },
            dismissButton = {
                TextButton(onClick = { deletingDeckFileName = null }) {
                    Text("キャンセル")
                }
            }
        )
    }

    if (showAddCardDialog && activeDeck != null) {
        AddCardDialog(
            deckTitle = activeDeck.title,
            onDismiss = { showAddCardDialog = false },
            onAdd = { term, meaning ->
                if (allCards.size >= MAX_CARDS_PER_DECK) {
                    showAddCardDialog = false
                    limitMessage = "1ファイルあたりの単語は最大${MAX_CARDS_PER_DECK}語まで登録できます。"
                } else {
                    val updatedCards = allCards + FlashCard(
                        term = term.trim().take(MAX_WORD_LENGTH),
                        meaning = meaning.trim().take(MAX_MEANING_LENGTH),
                        status = CardStatus.UNLEARNED,
                        selectedStatuses = setOf(CardStatus.UNLEARNED)
                    )
                    updateActiveDeckCards(updatedCards)
                    showAddCardDialog = false
                }
            }
        )
    }

    val editIdx = editingCardIndex
    if (editIdx != null && editIdx in allCards.indices) {
        val targetCard = allCards[editIdx]
        EditCardDialog(
            initialCard = targetCard,
            currentIndex = editIdx,
            totalCount = allCards.size,
            onMoveUp = {
                if (editIdx > 0) {
                    editingCardIndex = reorderCard(editIdx, editIdx - 1)
                }
            },
            onMoveDown = {
                if (editIdx < allCards.lastIndex) {
                    editingCardIndex = reorderCard(editIdx, editIdx + 1)
                }
            },
            onDismiss = { editingCardIndex = null },
            onSave = { newTerm, newMeaning, newStatusSet ->
                val primaryStatus = newStatusSet.firstOrNull() ?: CardStatus.UNLEARNED
                val updatedCards = allCards.mapIndexed { idx, card ->
                    if (idx == editIdx) {
                        card.copy(
                            term = newTerm.trim().take(MAX_WORD_LENGTH),
                            meaning = newMeaning.trim().take(MAX_MEANING_LENGTH),
                            status = primaryStatus,
                            selectedStatuses = newStatusSet
                        )
                    } else {
                        card
                    }
                }
                updateActiveDeckCards(updatedCards)
                editingCardIndex = null
            }
        )
    }

    val deleteIdx = deletingCardIndex
    if (deleteIdx != null && deleteIdx in allCards.indices) {
        val targetCard = allCards[deleteIdx]
        AlertDialog(
            onDismissRequest = { deletingCardIndex = null },
            title = { Text("単語を削除") },
            text = { Text("「${targetCard.term}」を削除しますか？") },
            confirmButton = {
                Button(
                    onClick = {
                        val updatedCards = allCards.filterIndexed { idx, _ -> idx != deleteIdx }
                        updateActiveDeckCards(updatedCards)
                        deletingCardIndex = null
                    }
                ) {
                    Text("削除")
                }
            },
            dismissButton = {
                TextButton(onClick = { deletingCardIndex = null }) {
                    Text("キャンセル")
                }
            }
        )
    }

    when (currentScreen) {
        AppScreen.Start -> {
            val currentSaved = savedSession
            Column(
                modifier = modifier
                    .fillMaxSize()
                    .background(IconVividBlue)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 24.dp, vertical = 24.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center
                ) {
                    Text(
                        text = "単語",
                        fontSize = 84.sp,
                        lineHeight = 92.sp,
                        fontWeight = FontWeight.ExtraBold,
                        color = Color.White
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                    TitleButterflyMark(
                        modifier = Modifier.size(104.dp),
                        tint = Color.White
                    )
                }

                Spacer(modifier = Modifier.height(44.dp))

                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(18.dp),
                        colors = CardDefaults.cardColors(
                            containerColor = Color.White
                        ),
                        elevation = CardDefaults.cardElevation(defaultElevation = 4.dp)
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(
                                text = "中断中の学習データ",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold,
                                color = IconVividBlue
                            )
                            if (currentSaved != null) {
                                Text(
                                    text = "${currentSaved.deckTitle}（${currentSaved.currentIndex + 1} / ${currentSaved.cards.size} 問目）",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = Color(0xFF111827)
                                )
                                Text(
                                    text = currentSaved.selection.title(),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = Color(0xFF4B5563)
                                )
                            } else {
                                Text(
                                    text = "保存された途中データはありません",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = Color(0xFF4B5563)
                                )
                            }
                        }
                    }

                    Button(
                        onClick = {
                            if (currentSaved != null) {
                                resumeSavedSession(currentSaved)
                            }
                        },
                        enabled = currentSaved != null,
                        shape = RoundedCornerShape(16.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Color.White,
                            contentColor = IconVividBlue,
                            disabledContainerColor = Color.White.copy(alpha = 0.35f),
                            disabledContentColor = Color.White.copy(alpha = 0.7f)
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(56.dp)
                    ) {
                        Text(
                            text = "つづきから",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                    }

                    OutlinedButton(
                        onClick = { startFromBeginning() },
                        shape = RoundedCornerShape(16.dp),
                        border = BorderStroke(1.5.dp, Color.White),
                        colors = ButtonDefaults.outlinedButtonColors(
                            containerColor = IconDeepBlue.copy(alpha = 0.45f),
                            contentColor = Color.White
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(56.dp)
                    ) {
                        Text(
                            text = "はじめから",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }

        AppScreen.Menu -> {
            Column(
                modifier = modifier
                    .fillMaxSize()
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "単語",
                            style = MaterialTheme.typography.headlineMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        TitleButterflyMark(
                            modifier = Modifier.size(44.dp),
                            tint = MaterialTheme.colorScheme.onBackground
                        )
                    }
                    OutlinedButton(
                        onClick = { currentScreen = AppScreen.Start },
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                    ) {
                        Text(
                            text = "↩ タイトル画面",
                            style = MaterialTheme.typography.labelLarge
                        )
                    }
                }

                Button(
                    onClick = {
                        if (isDeckLimitReached) {
                            limitMessage = "ファイルは最大${MAX_DECK_FILES}件まで作成できます。不要なファイルを削除してから作成してください。"
                        } else {
                            showCreateDeckDialog = true
                        }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(50.dp)
                ) {
                    Text("+ 新規ファイル作成（${decks.size}/${MAX_DECK_FILES}）")
                }

                Text(
                    text = "既存ファイルを選択（${decks.size}/${MAX_DECK_FILES}件）",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold
                )

                if (decks.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "ファイルがありません。「+ 新規ファイル作成」から作ってみましょう。",
                            style = MaterialTheme.typography.bodyMedium,
                            textAlign = TextAlign.Center
                        )
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        itemsIndexed(decks, key = { _, deck -> deck.fileName }) { _, deck ->
                            val dLearned = deck.cards.count { CardStatus.LEARNED in it.effectiveStatuses() }
                            val dUnlearned = deck.cards.count { CardStatus.UNLEARNED in it.effectiveStatuses() }
                            val dWeak = deck.cards.count { CardStatus.WEAK in it.effectiveStatuses() }

                            Card(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { openDeck(deck.fileName) },
                                colors = CardDefaults.cardColors(
                                    containerColor = MaterialTheme.colorScheme.surfaceVariant
                                )
                            ) {
                                Column(modifier = Modifier.padding(14.dp)) {
                                    Text(
                                        text = deck.title,
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Spacer(modifier = Modifier.height(4.dp))
                                    Text(
                                        text = "${deck.cards.size}/${MAX_CARDS_PER_DECK}語（定着:$dLearned / 未定着:$dUnlearned / 要復習:$dWeak）",
                                        style = MaterialTheme.typography.bodySmall
                                    )
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.End
                                    ) {
                                        TextButton(onClick = { editingDeckFileName = deck.fileName }) {
                                            Text("編集")
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        AppScreen.DeckDetail -> {
            if (activeDeck == null) {
                currentScreen = AppScreen.Menu
                return
            }

            val learnedCount = allCards.count { CardStatus.LEARNED in it.effectiveStatuses() }
            val unlearnedCount = allCards.count { CardStatus.UNLEARNED in it.effectiveStatuses() }
            val weakCount = allCards.count { CardStatus.WEAK in it.effectiveStatuses() }

            fun countFor(status: CardStatus): Int = when (status) {
                CardStatus.LEARNED -> learnedCount
                CardStatus.UNLEARNED -> unlearnedCount
                CardStatus.WEAK -> weakCount
            }

            val matchedBySelectionCount = if (selectedStatuses.isEmpty()) {
                0
            } else {
                allCards.count { it.matchesFilter(selectedStatuses) }
            }

            val density = LocalDensity.current
            val fallbackCardHeightPx = with(density) { 104.dp.toPx() }
            val itemSpacingPx = with(density) { 10.dp.toPx() }

            var draggingSourceIndex by remember { mutableStateOf<Int?>(null) }
            var draggingTargetIndex by remember { mutableStateOf<Int?>(null) }
            var totalDragY by remember { mutableFloatStateOf(0f) }
            val itemHeightsPx = remember { mutableStateMapOf<Int, Float>() }

            fun computeTargetIndex(sourceIdx: Int, cumulativeY: Float): Int {
                var target = sourceIdx
                if (cumulativeY > 0f) {
                    var threshold = 0f
                    var idx = sourceIdx
                    while (idx < allCards.lastIndex) {
                        val nextHeight = itemHeightsPx[idx + 1] ?: fallbackCardHeightPx
                        val step = nextHeight + itemSpacingPx
                        threshold += step * 0.55f
                        if (cumulativeY >= threshold) {
                            target = idx + 1
                            idx += 1
                            threshold += step * 0.45f
                        } else {
                            break
                        }
                    }
                } else if (cumulativeY < 0f) {
                    val absY = -cumulativeY
                    var threshold = 0f
                    var idx = sourceIdx
                    while (idx > 0) {
                        val prevHeight = itemHeightsPx[idx - 1] ?: fallbackCardHeightPx
                        val step = prevHeight + itemSpacingPx
                        threshold += step * 0.55f
                        if (absY >= threshold) {
                            target = idx - 1
                            idx -= 1
                            threshold += step * 0.45f
                        } else {
                            break
                        }
                    }
                }
                return target
            }

            LazyColumn(
                modifier = modifier
                    .fillMaxSize()
                    .padding(horizontal = 16.dp),
                userScrollEnabled = draggingSourceIndex == null,
                contentPadding = PaddingValues(vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                item(key = "back_button") {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.Start,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedButton(
                            onClick = { currentScreen = AppScreen.Menu },
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                        ) {
                            Text(
                                text = "↩ ファイル選択",
                                style = MaterialTheme.typography.labelLarge
                            )
                        }
                    }
                }

                item(key = "deck_header") {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(
                                text = activeDeck.title,
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = "${allCards.size}/${MAX_CARDS_PER_DECK}語（定着:${learnedCount} / 未定着:${unlearnedCount} / 要復習:${weakCount}）",
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                    }
                }

                item(key = "study_filter_card") {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.surfaceVariant
                        )
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = "ステータス絞り込み（複数選択可）:",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                CardStatus.entries.forEach { status ->
                                    val isSelected = status in selectedStatuses
                                    FilterChip(
                                        selected = isSelected,
                                        onClick = {
                                            selectedStatuses = if (isSelected) {
                                                selectedStatuses - status
                                            } else {
                                                selectedStatuses + status
                                            }
                                        },
                                        label = { Text("${status.label}（${countFor(status)}）") },
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "出題順:",
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.Bold
                                )
                                StudyOrder.entries.forEach { order ->
                                    FilterChip(
                                        selected = selectedOrder == order,
                                        onClick = { selectedOrder = order },
                                        label = { Text(order.label) }
                                    )
                                }
                            }

                            val chosenLabel = if (selectedStatuses.isEmpty()) {
                                "未選択"
                            } else {
                                selectedStatuses.joinToString("・") { it.label }
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Button(
                                    onClick = {
                                        startStudy(
                                            allCardsMode = false,
                                            statuses = selectedStatuses,
                                            order = selectedOrder
                                        )
                                    },
                                    enabled = selectedStatuses.isNotEmpty() && matchedBySelectionCount > 0,
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Text("${chosenLabel}（${matchedBySelectionCount}）")
                                }

                                OutlinedButton(
                                    onClick = {
                                        startStudy(
                                            allCardsMode = true,
                                            statuses = emptySet(),
                                            order = selectedOrder
                                        )
                                    },
                                    enabled = allCards.isNotEmpty(),
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Text("全単語（${allCards.size}）")
                                }
                            }
                        }
                    }
                }

                item(key = "card_list_header") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 4.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "登録単語一覧（${allCards.size}/${MAX_CARDS_PER_DECK}件）",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold
                        )
                        Button(
                            onClick = {
                                if (isCardLimitReached) {
                                    limitMessage = "1ファイルあたりの単語は最大${MAX_CARDS_PER_DECK}語まで登録できます。"
                                } else {
                                    showAddCardDialog = true
                                }
                            }
                        ) {
                            Text("+ 追加")
                        }
                    }
                }

                if (allCards.isEmpty()) {
                    item(key = "empty_cards_hint") {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 48.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "まだ単語がありません。一覧の「+ 追加」から登録してください。",
                                style = MaterialTheme.typography.bodyMedium,
                                textAlign = TextAlign.Center
                            )
                        }
                    }
                } else {
                    itemsIndexed(
                        items = allCards,
                        key = { index, card -> "${index}_${card.term}_${card.meaning.hashCode()}" }
                    ) { index, card ->
                        val isDraggingThis = draggingSourceIndex == index
                        val srcIdx = draggingSourceIndex
                        val tgtIdx = draggingTargetIndex
                        val currentIndexState by rememberUpdatedState(index)

                        val previewShiftY = if (!isDraggingThis && srcIdx != null && tgtIdx != null) {
                            val sourceHeight = (itemHeightsPx[srcIdx] ?: fallbackCardHeightPx) + itemSpacingPx
                            when {
                                srcIdx < tgtIdx && index in (srcIdx + 1)..tgtIdx -> -sourceHeight
                                srcIdx > tgtIdx && index in tgtIdx until srcIdx -> sourceHeight
                                else -> 0f
                            }
                        } else {
                            0f
                        }

                        Card(
                            modifier = Modifier
                                .fillMaxWidth()
                                .zIndex(if (isDraggingThis) 3f else 0f)
                                .onGloballyPositioned { coordinates ->
                                    itemHeightsPx[index] = coordinates.size.height.toFloat()
                                }
                                .graphicsLayer {
                                    translationY = if (isDraggingThis) totalDragY else previewShiftY
                                    shadowElevation = if (isDraggingThis) 12.dp.toPx() else 0f
                                },
                            colors = CardDefaults.cardColors(
                                containerColor = if (isDraggingThis) {
                                    MaterialTheme.colorScheme.secondaryContainer
                                } else {
                                    MaterialTheme.colorScheme.surfaceVariant
                                }
                            )
                        ) {
                            Column(
                                modifier = Modifier.padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.Top
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .padding(end = 8.dp)
                                            .pointerInput(card.term, card.meaning) {
                                                detectDragGestures(
                                                    onDragStart = {
                                                        val start = currentIndexState
                                                        draggingSourceIndex = start
                                                        draggingTargetIndex = start
                                                        totalDragY = 0f
                                                    },
                                                    onDrag = { change, dragAmount ->
                                                        change.consume()
                                                        val start = draggingSourceIndex ?: return@detectDragGestures
                                                        totalDragY += dragAmount.y
                                                        draggingTargetIndex = computeTargetIndex(start, totalDragY)
                                                    },
                                                    onDragEnd = {
                                                        val start = draggingSourceIndex
                                                        val target = draggingTargetIndex
                                                        if (start != null && target != null && start != target) {
                                                            reorderCard(start, target)
                                                        }
                                                        draggingSourceIndex = null
                                                        draggingTargetIndex = null
                                                        totalDragY = 0f
                                                    },
                                                    onDragCancel = {
                                                        draggingSourceIndex = null
                                                        draggingTargetIndex = null
                                                        totalDragY = 0f
                                                    }
                                                )
                                            }
                                            .padding(horizontal = 6.dp, vertical = 2.dp),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            text = "≡",
                                            style = MaterialTheme.typography.titleLarge,
                                            fontWeight = FontWeight.Bold,
                                            color = if (isDraggingThis) {
                                                MaterialTheme.colorScheme.primary
                                            } else {
                                                MaterialTheme.colorScheme.onSurfaceVariant
                                            }
                                        )
                                    }

                                    Spacer(modifier = Modifier.width(2.dp))

                                    Text(
                                        text = "${index + 1}. ${card.term}",
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier
                                            .weight(1f)
                                            .padding(end = 8.dp)
                                    )
                                    Text(
                                        text = "[${card.statusSummaryLabel()}]",
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.Bold
                                    )
                                }

                                Text(
                                    text = card.meaning,
                                    style = MaterialTheme.typography.bodyMedium,
                                    modifier = Modifier.fillMaxWidth()
                                )

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.End,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    TextButton(onClick = { editingCardIndex = index }) {
                                        Text("変更")
                                    }
                                    TextButton(onClick = { deletingCardIndex = index }) {
                                        Text("削除", color = MaterialTheme.colorScheme.error)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        AppScreen.Study -> {
            val safeIndex = currentIndex.coerceIn(0, (sessionCards.size - 1).coerceAtLeast(0))
            val currentCard = sessionCards.getOrNull(safeIndex)?.let { latestCardFor(it) }

            Column(
                modifier = modifier
                    .fillMaxSize()
                    .padding(horizontal = 20.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.SpaceBetween,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedButton(
                        onClick = { currentScreen = AppScreen.DeckDetail },
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                    ) {
                        Text(
                            text = "↩ ファイル画面",
                            style = MaterialTheme.typography.labelLarge
                        )
                    }
                    Text(
                        text = if (isFinished || sessionCards.isEmpty()) {
                            "完了"
                        } else {
                            "${safeIndex + 1} / ${sessionCards.size} 問目"
                        },
                        style = MaterialTheme.typography.titleMedium
                    )
                    Text(
                        text = activeStudySelection.title(),
                        style = MaterialTheme.typography.labelLarge
                    )
                }

                if (sessionCards.isEmpty()) {
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .verticalScroll(rememberScrollState()),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        Text(
                            text = if (allCards.isEmpty()) {
                                "このファイルにはまだ単語がありません。前の画面の一覧にある「+ 追加」から登録しましょう！"
                            } else {
                                "「${activeStudySelection.title()}」に該当する単語はありません！"
                            },
                            style = MaterialTheme.typography.titleMedium,
                            textAlign = TextAlign.Center
                        )
                        Spacer(modifier = Modifier.height(16.dp))
                        Button(onClick = { currentScreen = AppScreen.DeckDetail }) {
                            Text("↩ ファイル画面へ戻る")
                        }
                    }
                } else if (isFinished || currentCard == null) {
                    val learnedCount = allCards.count { CardStatus.LEARNED in it.effectiveStatuses() }
                    val unlearnedCount = allCards.count { CardStatus.UNLEARNED in it.effectiveStatuses() }
                    val weakCount = allCards.count { CardStatus.WEAK in it.effectiveStatuses() }

                    fun finishCountFor(status: CardStatus): Int = when (status) {
                        CardStatus.LEARNED -> learnedCount
                        CardStatus.UNLEARNED -> unlearnedCount
                        CardStatus.WEAK -> weakCount
                    }

                    val reviewMatchedCount = if (finishReviewStatuses.isEmpty()) {
                        0
                    } else {
                        allCards.count { it.matchesFilter(finishReviewStatuses) }
                    }
                    val reviewLabel = if (finishReviewStatuses.isEmpty()) {
                        "未選択"
                    } else {
                        finishReviewStatuses.joinToString("・") { it.label }
                    }

                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState()),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = "1周おつかれさまでした！",
                            style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "定着: ${learnedCount} / 未定着: ${unlearnedCount} / 要復習: ${weakCount}",
                            style = MaterialTheme.typography.titleMedium
                        )

                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            colors = CardDefaults.cardColors(
                                containerColor = MaterialTheme.colorScheme.surfaceVariant
                            )
                        ) {
                            Column(
                                modifier = Modifier.padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Text(
                                    text = "ステータスを選んで復習（複数選択可）:",
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.Bold
                                )
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    CardStatus.entries.forEach { status ->
                                        val isSelected = status in finishReviewStatuses
                                        FilterChip(
                                            selected = isSelected,
                                            onClick = {
                                                finishReviewStatuses = if (isSelected) {
                                                    finishReviewStatuses - status
                                                } else {
                                                    finishReviewStatuses + status
                                                }
                                            },
                                            label = { Text("${status.label}（${finishCountFor(status)}）") },
                                            modifier = Modifier.weight(1f)
                                        )
                                    }
                                }
                                Button(
                                    onClick = {
                                        selectedStatuses = finishReviewStatuses
                                        startStudy(
                                            allCardsMode = false,
                                            statuses = finishReviewStatuses,
                                            order = selectedOrder
                                        )
                                    },
                                    enabled = finishReviewStatuses.isNotEmpty() && reviewMatchedCount > 0,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(48.dp)
                                ) {
                                    Text("${reviewLabel}を復習（${reviewMatchedCount}）")
                                }
                            }
                        }

                        OutlinedButton(
                            onClick = { restartCurrentStudy() },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("もう一度このセットを解く")
                        }

                        OutlinedButton(
                            onClick = { currentScreen = AppScreen.DeckDetail },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("↩ ファイル画面へ戻る")
                        }
                    }
                } else {
                    val cardStatusSet = currentCard.effectiveStatuses()
                    val hasMemo = !sessionMemos[safeIndex].isNullOrBlank()
                    val cardContentScrollState = rememberScrollState(initial = 0)

                    LaunchedEffect(safeIndex, isAnswerShown) {
                        cardContentScrollState.scrollTo(0)
                    }

                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .padding(vertical = 8.dp),
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(bottom = 8.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            OutlinedButton(
                                onClick = { editingStudyCard = currentCard },
                                modifier = Modifier.height(34.dp),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp)
                            ) {
                                Text(
                                    text = "編集",
                                    style = MaterialTheme.typography.labelMedium
                                )
                            }
                            OutlinedButton(
                                onClick = { memoDialogIndex = safeIndex },
                                modifier = Modifier.height(34.dp),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp)
                            ) {
                                Text(
                                    text = if (hasMemo) "✓ メモ" else "メモ",
                                    style = MaterialTheme.typography.labelMedium
                                )
                            }
                        }

                        Card(
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f, fill = false)
                                .heightIn(min = 180.dp)
                                .clickable {
                                    if (!isAnswerShown) {
                                        isAnswerShown = true
                                    }
                                },
                            elevation = CardDefaults.cardElevation(defaultElevation = 4.dp)
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .verticalScroll(cardContentScrollState)
                                    .padding(horizontal = 20.dp, vertical = 18.dp),
                                verticalArrangement = Arrangement.Center,
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Text(
                                    text = "[${currentCard.statusSummaryLabel()}]",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )

                                Spacer(modifier = Modifier.height(12.dp))

                                Text(
                                    text = currentCard.term,
                                    style = MaterialTheme.typography.titleLarge.copy(
                                        fontSize = 18.sp,
                                        lineHeight = 26.sp
                                    ),
                                    fontWeight = FontWeight.Bold,
                                    textAlign = TextAlign.Center
                                )

                                if (isAnswerShown) {
                                    Spacer(modifier = Modifier.height(14.dp))
                                    HorizontalDivider(modifier = Modifier.padding(horizontal = 12.dp))
                                    Spacer(modifier = Modifier.height(14.dp))
                                    Text(
                                        text = currentCard.meaning,
                                        style = MaterialTheme.typography.bodyLarge.copy(
                                            fontSize = 15.sp,
                                            lineHeight = 23.sp
                                        ),
                                        textAlign = TextAlign.Center
                                    )
                                }
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(8.dp))

                    if (isAnswerShown) {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Text(
                                text = "ステータスを選択（複数選択可）:",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                CardStatus.entries.forEach { statusOption ->
                                    val isSelected = statusOption in cardStatusSet
                                    if (isSelected) {
                                        Button(
                                            onClick = { toggleCardStatus(currentCard, statusOption) },
                                            modifier = Modifier
                                                .weight(1f)
                                                .height(48.dp)
                                        ) {
                                            Text("✓ ${statusOption.label}")
                                        }
                                    } else {
                                        OutlinedButton(
                                            onClick = { toggleCardStatus(currentCard, statusOption) },
                                            modifier = Modifier
                                                .weight(1f)
                                                .height(48.dp)
                                        ) {
                                            Text(statusOption.label)
                                        }
                                    }
                                }
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                OutlinedButton(
                                    onClick = { moveToPreviousStudyCard() },
                                    enabled = safeIndex > 0,
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(52.dp)
                                ) {
                                    Text("前の問題へ")
                                }
                                Button(
                                    onClick = { moveToNextStudyCard() },
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(52.dp)
                                ) {
                                    Text("次の問題へ")
                                }
                            }
                        }
                    } else {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedButton(
                                onClick = { moveToPreviousStudyCard() },
                                enabled = safeIndex > 0,
                                modifier = Modifier
                                    .weight(1f)
                                    .height(52.dp)
                            ) {
                                Text("前の問題へ")
                            }
                            Button(
                                onClick = { isAnswerShown = true },
                                modifier = Modifier
                                    .weight(1f)
                                    .height(52.dp)
                            ) {
                                Text("意味を表示")
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StudyMemoDialog(
    card: FlashCard,
    isAnswerShown: Boolean,
    initialMemo: String,
    onDismiss: () -> Unit,
    onSave: (memo: String) -> Unit
) {
    var memoInput by remember(card.term, initialMemo) {
        mutableStateOf(initialMemo.take(MAX_MEMO_LENGTH))
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("メモ（${card.term}）") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (isAnswerShown) {
                    Card(
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.surfaceVariant
                        ),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(
                                text = "意味・解説",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = card.meaning,
                                style = MaterialTheme.typography.bodyMedium
                            )
                        }
                    }
                }
                OutlinedTextField(
                    value = memoInput,
                    onValueChange = { rawInput ->
                        if (rawInput.length <= MAX_MEMO_LENGTH) {
                            memoInput = rawInput
                        }
                    },
                    label = { Text("メモ（最大${MAX_MEMO_LENGTH}文字）") },
                    supportingText = {
                        Text("${memoInput.length} / ${MAX_MEMO_LENGTH}文字")
                    },
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(onClick = { onSave(memoInput) }) {
                Text("保存")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("キャンセル")
            }
        }
    )
}

@Composable
private fun DeckFileEditDialog(
    deck: DeckFile,
    onDismiss: () -> Unit,
    onSaveTitle: (newTitle: String) -> Unit,
    onDeleteDeck: () -> Unit
) {
    var titleInput by remember(deck.fileName, deck.title) {
        mutableStateOf(deck.title.take(MAX_FILE_NAME_LENGTH))
    }
    var isError by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("ファイルの編集") },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                OutlinedTextField(
                    value = titleInput,
                    onValueChange = { rawInput ->
                        val filtered = rawInput.replace("\n", "")
                        if (filtered.length <= MAX_FILE_NAME_LENGTH) {
                            titleInput = filtered
                            isError = false
                        }
                    },
                    label = { Text("ファイル名（最大${MAX_FILE_NAME_LENGTH}文字）") },
                    supportingText = {
                        Text("${titleInput.length} / ${MAX_FILE_NAME_LENGTH}文字")
                    },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                if (isError) {
                    Text(
                        text = "ファイル名を入力してください。",
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TextButton(onClick = onDeleteDeck) {
                        Text("ファイルを削除", color = MaterialTheme.colorScheme.error)
                    }
                    Button(
                        onClick = {
                            val trimmed = titleInput.trim()
                            if (trimmed.isEmpty() || trimmed.length > MAX_FILE_NAME_LENGTH) {
                                isError = true
                            } else {
                                onSaveTitle(trimmed)
                            }
                        }
                    ) {
                        Text("名前を保存")
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("キャンセル")
            }
        }
    )
}

@Composable
private fun CreateDeckDialog(
    onDismiss: () -> Unit,
    onCreate: (title: String) -> Unit
) {
    var title by remember { mutableStateOf("") }
    var isError by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("新規単語帳ファイルを作成") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = title,
                    onValueChange = { rawInput ->
                        val filtered = rawInput.replace("\n", "")
                        if (filtered.length <= MAX_FILE_NAME_LENGTH) {
                            title = filtered
                            isError = false
                        }
                    },
                    label = { Text("単語帳名（最大${MAX_FILE_NAME_LENGTH}文字）") },
                    supportingText = {
                        Text("${title.length} / ${MAX_FILE_NAME_LENGTH}文字")
                    },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                if (isError) {
                    Text(
                        text = "単語帳名を入力してください。",
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val trimmed = title.trim()
                    if (trimmed.isEmpty() || trimmed.length > MAX_FILE_NAME_LENGTH) {
                        isError = true
                    } else {
                        onCreate(trimmed)
                    }
                }
            ) {
                Text("作成")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("キャンセル")
            }
        }
    )
}

@Composable
private fun AddCardDialog(
    deckTitle: String,
    onDismiss: () -> Unit,
    onAdd: (term: String, meaning: String) -> Unit
) {
    var term by remember { mutableStateOf("") }
    var meaning by remember { mutableStateOf("") }
    var isError by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("単語を追加（$deckTitle）") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                OutlinedTextField(
                    value = term,
                    onValueChange = { rawInput ->
                        val filtered = rawInput.replace("\n", "")
                        if (filtered.length <= MAX_WORD_LENGTH) {
                            term = filtered
                            isError = false
                        }
                    },
                    label = { Text("用語（最大${MAX_WORD_LENGTH}文字）") },
                    supportingText = {
                        Text("${term.length} / ${MAX_WORD_LENGTH}文字")
                    },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = meaning,
                    onValueChange = { rawInput ->
                        if (rawInput.length <= MAX_MEANING_LENGTH) {
                            meaning = rawInput
                            isError = false
                        }
                    },
                    label = { Text("意味・解説（最大${MAX_MEANING_LENGTH}文字）") },
                    supportingText = {
                        Text("${meaning.length} / ${MAX_MEANING_LENGTH}文字")
                    },
                    modifier = Modifier.fillMaxWidth()
                )
                if (isError) {
                    Text(
                        text = "用語と意味の両方を入力してください。",
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val trimmedTerm = term.trim()
                    val trimmedMeaning = meaning.trim()
                    if (
                        trimmedTerm.isEmpty() ||
                        trimmedMeaning.isEmpty() ||
                        trimmedTerm.length > MAX_WORD_LENGTH ||
                        trimmedMeaning.length > MAX_MEANING_LENGTH
                    ) {
                        isError = true
                    } else {
                        onAdd(trimmedTerm, trimmedMeaning)
                    }
                }
            ) {
                Text("追加")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("キャンセル")
            }
        }
    )
}

@Composable
private fun EditCardDialog(
    initialCard: FlashCard,
    currentIndex: Int,
    totalCount: Int,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    onDismiss: () -> Unit,
    onSave: (term: String, meaning: String, statusSet: Set<CardStatus>) -> Unit,
    showReorderButtons: Boolean = true
) {
    var term by remember { mutableStateOf(initialCard.term.take(MAX_WORD_LENGTH)) }
    var meaning by remember { mutableStateOf(initialCard.meaning.take(MAX_MEANING_LENGTH)) }
    var statusSet by remember { mutableStateOf(initialCard.effectiveStatuses()) }
    var isError by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("単語を変更（${currentIndex + 1} / ${totalCount}番目）") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedTextField(
                    value = term,
                    onValueChange = { rawInput ->
                        val filtered = rawInput.replace("\n", "")
                        if (filtered.length <= MAX_WORD_LENGTH) {
                            term = filtered
                            isError = false
                        }
                    },
                    label = { Text("用語（最大${MAX_WORD_LENGTH}文字）") },
                    supportingText = {
                        Text("${term.length} / ${MAX_WORD_LENGTH}文字")
                    },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = meaning,
                    onValueChange = { rawInput ->
                        if (rawInput.length <= MAX_MEANING_LENGTH) {
                            meaning = rawInput
                            isError = false
                        }
                    },
                    label = { Text("意味・解説（最大${MAX_MEANING_LENGTH}文字）") },
                    supportingText = {
                        Text("${meaning.length} / ${MAX_MEANING_LENGTH}文字")
                    },
                    modifier = Modifier.fillMaxWidth()
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    CardStatus.entries.forEach { itemStatus ->
                        val isSelected = itemStatus in statusSet
                        FilterChip(
                            selected = isSelected,
                            onClick = {
                                statusSet = if (isSelected) {
                                    if (statusSet.size > 1) statusSet - itemStatus else statusSet
                                } else {
                                    statusSet + itemStatus
                                }
                            },
                            label = { Text(itemStatus.label) },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
                if (showReorderButtons) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "順番:",
                            style = MaterialTheme.typography.labelLarge
                        )
                        OutlinedButton(
                            onClick = onMoveUp,
                            enabled = currentIndex > 0,
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("↑ 上へ")
                        }
                        OutlinedButton(
                            onClick = onMoveDown,
                            enabled = currentIndex < totalCount - 1,
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("↓ 下へ")
                        }
                    }
                }
                if (isError) {
                    Text(
                        text = "用語と意味の両方を入力してください。",
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val trimmedTerm = term.trim()
                    val trimmedMeaning = meaning.trim()
                    if (
                        trimmedTerm.isEmpty() ||
                        trimmedMeaning.isEmpty() ||
                        trimmedTerm.length > MAX_WORD_LENGTH ||
                        trimmedMeaning.length > MAX_MEANING_LENGTH
                    ) {
                        isError = true
                    } else {
                        onSave(trimmedTerm, trimmedMeaning, statusSet)
                    }
                }
            ) {
                Text("保存")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("キャンセル")
            }
        }
    )
}

@Preview(showBackground = true)
@Composable
fun FlashCardPreview() {
    TangoTyouTheme {
        FlashCardApp()
    }
}