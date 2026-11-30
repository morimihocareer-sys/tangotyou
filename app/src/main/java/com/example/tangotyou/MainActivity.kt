package com.example.tangotyou

import android.content.Context
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.example.tangotyou.ui.theme.TangoTyouTheme
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Random

private const val MAX_DECK_FILES = 10
private const val MAX_CARDS_PER_DECK = 50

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

private enum class AppScreen {
    Menu,
    DeckDetail,
    Study
}

private const val DECK_PREFIX = "deck_"
private const val DECK_SUFFIX = ".json"
private const val LEGACY_SAMPLE_FILE = "deck_sample_it.json"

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
        val cardsArray = root.optJSONArray("cards") ?: JSONArray()
        val cards = mutableListOf<FlashCard>()
        val limit = minOf(cardsArray.length(), MAX_CARDS_PER_DECK)
        for (i in 0 until limit) {
            val obj = cardsArray.optJSONObject(i) ?: continue
            val term = obj.optString("term", "")
            val meaning = obj.optString("meaning", "")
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

private fun createNewDeckFile(context: Context, title: String): DeckFile {
    val cleanTitle = title.trim().ifBlank { "新しい単語帳" }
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
fun FlashCardApp(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val decksState = remember { mutableStateOf(loadAllDecksFromStorage(context)) }
    val decks = decksState.value

    var selectedFileName by remember { mutableStateOf<String?>(decks.firstOrNull()?.fileName) }
    var currentScreen by remember { mutableStateOf(AppScreen.Menu) }

    var selectedStatuses by remember { mutableStateOf(setOf(CardStatus.WEAK)) }
    var selectedOrder by remember { mutableStateOf(StudyOrder.REGISTERED) }
    var sessionCounter by remember { mutableIntStateOf(0) }
    var activeStudySelection by remember { mutableStateOf(StudySelection(allCards = true)) }
    var sessionCards by remember { mutableStateOf<List<FlashCard>>(emptyList()) }

    var currentIndex by remember { mutableIntStateOf(0) }
    var isAnswerShown by remember { mutableStateOf(false) }
    var isFinished by remember { mutableStateOf(false) }

    var showCreateDeckDialog by remember { mutableStateOf(false) }
    var editingDeckFileName by remember { mutableStateOf<String?>(null) }
    var deletingDeckFileName by remember { mutableStateOf<String?>(null) }

    var showAddCardDialog by remember { mutableStateOf(false) }
    var editingCardIndex by remember { mutableStateOf<Int?>(null) }
    var deletingCardIndex by remember { mutableStateOf<Int?>(null) }
    var limitMessage by remember { mutableStateOf<String?>(null) }

    val activeDeck = decks.find { it.fileName == selectedFileName } ?: decks.firstOrNull()
    val allCards = activeDeck?.cards.orEmpty()
    val isDeckLimitReached = decks.size >= MAX_DECK_FILES
    val isCardLimitReached = allCards.size >= MAX_CARDS_PER_DECK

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

    fun moveCard(fromIndex: Int, toIndex: Int): Int {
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
        val cleanTitle = newTitle.trim().ifBlank { return }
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
        activeStudySelection = selection
        sessionCards = buildStudyCards(allCards, selection)
        currentIndex = 0
        isAnswerShown = false
        isFinished = false
        currentScreen = AppScreen.Study
    }

    fun restartCurrentStudy() {
        sessionCounter += 1
        val selection = activeStudySelection.copy(sessionSeed = sessionCounter)
        activeStudySelection = selection
        sessionCards = buildStudyCards(allCards, selection)
        currentIndex = 0
        isAnswerShown = false
        isFinished = false
    }

    fun moveToNextStudyCard() {
        val safeIndex = currentIndex.coerceIn(0, (sessionCards.size - 1).coerceAtLeast(0))
        if (safeIndex + 1 < sessionCards.size) {
            currentIndex = safeIndex + 1
            isAnswerShown = false
        } else {
            isFinished = true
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

    if (limitMessage != null) {
        AlertDialog(
            onDismissRequest = { limitMessage = null },
            title = { Text("作成上限のお知らせ") },
            text = { Text(limitMessage.orEmpty()) },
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
                        term = term.trim(),
                        meaning = meaning.trim(),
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
                    editingCardIndex = moveCard(editIdx, editIdx - 1)
                }
            },
            onMoveDown = {
                if (editIdx < allCards.lastIndex) {
                    editingCardIndex = moveCard(editIdx, editIdx + 1)
                }
            },
            onDismiss = { editingCardIndex = null },
            onSave = { newTerm, newMeaning, newStatusSet ->
                val primaryStatus = newStatusSet.firstOrNull() ?: CardStatus.UNLEARNED
                val updatedCards = allCards.mapIndexed { idx, card ->
                    if (idx == editIdx) {
                        card.copy(
                            term = newTerm.trim(),
                            meaning = newMeaning.trim(),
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
        AppScreen.Menu -> {
            Column(
                modifier = modifier
                    .fillMaxSize()
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = "単語帳",
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.Bold
                )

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

            Column(
                modifier = modifier
                    .fillMaxSize()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.Start,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TextButton(onClick = { currentScreen = AppScreen.Menu }) {
                        Text("← ファイル選択")
                    }
                }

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

                Row(
                    modifier = Modifier.fillMaxWidth(),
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

                if (allCards.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "まだ単語がありません。一覧の「+ 追加」から登録してください。",
                            style = MaterialTheme.typography.bodyMedium,
                            textAlign = TextAlign.Center
                        )
                    }
                } else {
                    val stepPx = with(LocalDensity.current) { 72.dp.toPx() }
                    var draggedIndex by remember { mutableStateOf<Int?>(null) }
                    var dragOffsetY by remember { mutableFloatStateOf(0f) }

                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        itemsIndexed(
                            items = allCards,
                            key = { _, card -> "${card.term}_${card.meaning}_${card.hashCode()}" }
                        ) { index, card ->
                            val isDragging = draggedIndex == index
                            val currentIndexState by rememberUpdatedState(index)
                            val totalCardsState by rememberUpdatedState(allCards.size)

                            Card(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .zIndex(if (isDragging) 1f else 0f)
                                    .graphicsLayer {
                                        translationY = if (isDragging) dragOffsetY else 0f
                                        shadowElevation = if (isDragging) 8.dp.toPx() else 0f
                                    }
                                    .pointerInput(card) {
                                        detectDragGesturesAfterLongPress(
                                            onDragStart = {
                                                draggedIndex = currentIndexState
                                                dragOffsetY = 0f
                                            },
                                            onDrag = { change, dragAmount ->
                                                change.consume()
                                                dragOffsetY += dragAmount.y
                                                var activeIdx = draggedIndex ?: return@detectDragGesturesAfterLongPress
                                                while (dragOffsetY > stepPx && activeIdx < totalCardsState - 1) {
                                                    activeIdx = moveCard(activeIdx, activeIdx + 1)
                                                    draggedIndex = activeIdx
                                                    dragOffsetY -= stepPx
                                                }
                                                while (dragOffsetY < -stepPx && activeIdx > 0) {
                                                    activeIdx = moveCard(activeIdx, activeIdx - 1)
                                                    draggedIndex = activeIdx
                                                    dragOffsetY += stepPx
                                                }
                                            },
                                            onDragEnd = {
                                                draggedIndex = null
                                                dragOffsetY = 0f
                                            },
                                            onDragCancel = {
                                                draggedIndex = null
                                                dragOffsetY = 0f
                                            }
                                        )
                                    },
                                colors = CardDefaults.cardColors(
                                    containerColor = if (isDragging) {
                                        MaterialTheme.colorScheme.secondaryContainer
                                    } else {
                                        MaterialTheme.colorScheme.surfaceVariant
                                    }
                                )
                            ) {
                                Column(
                                    modifier = Modifier.padding(12.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = "≡ ${index + 1}. ${card.term}",
                                            style = MaterialTheme.typography.titleMedium,
                                            fontWeight = FontWeight.Bold,
                                            modifier = Modifier.weight(1f)
                                        )
                                        Text(
                                            text = "[${card.statusSummaryLabel()}]",
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = FontWeight.Bold
                                        )
                                    }

                                    Text(
                                        text = card.meaning,
                                        style = MaterialTheme.typography.bodyMedium
                                    )

                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Row {
                                            TextButton(
                                                onClick = { moveCard(index, index - 1) },
                                                enabled = index > 0
                                            ) {
                                                Text("↑")
                                            }
                                            TextButton(
                                                onClick = { moveCard(index, index + 1) },
                                                enabled = index < allCards.lastIndex
                                            ) {
                                                Text("↓")
                                            }
                                        }
                                        Row {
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
            }
        }

        AppScreen.Study -> {
            val safeIndex = currentIndex.coerceIn(0, (sessionCards.size - 1).coerceAtLeast(0))
            val currentCard = sessionCards.getOrNull(safeIndex)?.let { latestCardFor(it) }

            Column(
                modifier = modifier
                    .fillMaxSize()
                    .padding(20.dp),
                verticalArrangement = Arrangement.SpaceBetween,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TextButton(onClick = { currentScreen = AppScreen.DeckDetail }) {
                        Text("← ファイル画面")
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
                            Text("ファイル画面へ戻る")
                        }
                    }
                } else if (isFinished || currentCard == null) {
                    val learnedCount = allCards.count { CardStatus.LEARNED in it.effectiveStatuses() }
                    val unlearnedCount = allCards.count { CardStatus.UNLEARNED in it.effectiveStatuses() }
                    val weakCount = allCards.count { CardStatus.WEAK in it.effectiveStatuses() }

                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        Text(
                            text = "1周おつかれさまでした！",
                            style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(modifier = Modifier.height(12.dp))
                        Text(
                            text = "定着: ${learnedCount} / 未定着: ${unlearnedCount} / 要復習: ${weakCount}",
                            style = MaterialTheme.typography.titleMedium
                        )
                        Spacer(modifier = Modifier.height(24.dp))
                        Button(onClick = { restartCurrentStudy() }) {
                            Text("もう一度このセットを解く")
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                        TextButton(onClick = { currentScreen = AppScreen.DeckDetail }) {
                            Text("ファイル画面へ戻る")
                        }
                    }
                } else {
                    val cardStatusSet = currentCard.effectiveStatuses()

                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(250.dp)
                            .clickable {
                                if (!isAnswerShown) {
                                    isAnswerShown = true
                                }
                            },
                        elevation = CardDefaults.cardElevation(defaultElevation = 4.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(24.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(
                                    text = "ステータス: ${currentCard.statusSummaryLabel()}",
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.Bold
                                )
                                Spacer(modifier = Modifier.height(6.dp))
                                Text(
                                    text = if (isAnswerShown) {
                                        "単語＋意味（ステータス選択後に「次の問題へ」）"
                                    } else {
                                        "単語（タップで意味を表示）"
                                    },
                                    style = MaterialTheme.typography.labelMedium
                                )
                                Spacer(modifier = Modifier.height(16.dp))
                                Text(
                                    text = currentCard.term,
                                    style = MaterialTheme.typography.headlineMedium,
                                    fontWeight = FontWeight.Bold,
                                    textAlign = TextAlign.Center
                                )
                                if (isAnswerShown) {
                                    Spacer(modifier = Modifier.height(14.dp))
                                    Text(
                                        text = currentCard.meaning,
                                        style = MaterialTheme.typography.bodyLarge,
                                        textAlign = TextAlign.Center
                                    )
                                }
                            }
                        }
                    }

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

                            Button(
                                onClick = { moveToNextStudyCard() },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(52.dp)
                            ) {
                                Text("次の問題へ")
                            }
                        }
                    } else {
                        Button(
                            onClick = { isAnswerShown = true },
                            modifier = Modifier
                                .fillMaxWidth()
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

@Composable
private fun DeckFileEditDialog(
    deck: DeckFile,
    onDismiss: () -> Unit,
    onSaveTitle: (newTitle: String) -> Unit,
    onDeleteDeck: () -> Unit
) {
    var titleInput by remember(deck.fileName, deck.title) { mutableStateOf(deck.title) }
    var isError by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("ファイルの編集") },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                OutlinedTextField(
                    value = titleInput,
                    onValueChange = {
                        titleInput = it
                        isError = false
                    },
                    label = { Text("ファイル名") },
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
                            if (titleInput.isBlank()) {
                                isError = true
                            } else {
                                onSaveTitle(titleInput)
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
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = title,
                    onValueChange = {
                        title = it
                        isError = false
                    },
                    label = { Text("単語帳名を入力") },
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
                    if (title.isBlank()) {
                        isError = true
                    } else {
                        onCreate(title)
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
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = term,
                    onValueChange = {
                        term = it
                        isError = false
                    },
                    label = { Text("用語") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = meaning,
                    onValueChange = {
                        meaning = it
                        isError = false
                    },
                    label = { Text("意味・解説") },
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
                    if (term.isBlank() || meaning.isBlank()) {
                        isError = true
                    } else {
                        onAdd(term, meaning)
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
    onSave: (term: String, meaning: String, statusSet: Set<CardStatus>) -> Unit
) {
    var term by remember { mutableStateOf(initialCard.term) }
    var meaning by remember { mutableStateOf(initialCard.meaning) }
    var statusSet by remember { mutableStateOf(initialCard.effectiveStatuses()) }
    var isError by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("単語を変更（${currentIndex + 1} / ${totalCount}番目）") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = term,
                    onValueChange = {
                        term = it
                        isError = false
                    },
                    label = { Text("用語") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = meaning,
                    onValueChange = {
                        meaning = it
                        isError = false
                    },
                    label = { Text("意味・解説") },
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
                    if (term.isBlank() || meaning.isBlank()) {
                        isError = true
                    } else {
                        onSave(term, meaning, statusSet)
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