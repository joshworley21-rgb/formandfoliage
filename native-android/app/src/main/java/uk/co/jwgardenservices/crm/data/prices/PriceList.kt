package uk.co.jwgardenservices.crm.data.prices

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs

/** One size of one product at the supplier, as last checked. */
@Serializable
data class SupplierPrice(
    val code: String,
    val name: String,
    val size: String,
    val category: String,
    val priceIncVat: Double,
    val priceExVat: Double,
    /** The product page, relative to [SupplierParser.BASE]. */
    val path: String,
    val checkedAt: Long,
) {
    val label: String get() = if (size.isBlank()) name else "$name $size"
    val url: String get() = SupplierParser.BASE + path
}

/** A saved price list: every item, and when the check finished. */
@Serializable
data class PriceSnapshot(
    val supplier: String = "Country Supplies",
    val finishedAt: Long = 0L,
    val items: List<SupplierPrice> = emptyList(),
)

/** A price that moved between two monthly checks. */
data class PriceChange(val item: SupplierPrice, val before: Double) {
    val percent: Double get() = if (before == 0.0) 0.0 else (item.priceIncVat - before) / before * 100
}

/**
 * The supplier price list on the phone: this month's check and last month's,
 * saved as files so they work with no signal, plus search and month-on-month
 * changes. Prices are as shown on the website, without delivery.
 */
object PriceList {

    private const val DIR = "prices"
    private const val CURRENT = "current.json"
    private const val PREVIOUS = "previous.json"

    private val json = Json { ignoreUnknownKeys = true }

    private val _current = MutableStateFlow<PriceSnapshot?>(null)
    val current: StateFlow<PriceSnapshot?> = _current.asStateFlow()
    private var previousCache: PriceSnapshot? = null

    private fun dir(context: Context) = File(context.applicationContext.filesDir, DIR).apply { mkdirs() }

    /** This month's list, read from disk once. Empty until the first check finishes. */
    suspend fun load(context: Context): PriceSnapshot = withContext(Dispatchers.IO) {
        _current.value ?: read(File(dir(context), CURRENT)).also { _current.value = it }
    }

    /**
     * What the assistant prices from: the finished list, plus anything a check
     * still under way has found (newer prices win). So "price up bark" works
     * part way through the first check, not only after the last page.
     */
    suspend fun usable(context: Context): PriceSnapshot = withContext(Dispatchers.IO) {
        val saved = load(context)
        val (startedAt, found) = PriceCrawler.partial(context) ?: return@withContext saved
        merge(saved, found, startedAt)
    }

    internal fun merge(saved: PriceSnapshot, found: List<SupplierPrice>, startedAt: Long): PriceSnapshot {
        if (found.isEmpty()) return saved
        val byKey = LinkedHashMap<String, SupplierPrice>()
        saved.items.forEach { byKey[it.path + "|" + it.size] = it }
        found.forEach { byKey[it.path + "|" + it.size] = it }
        return saved.copy(
            finishedAt = if (saved.items.isEmpty()) startedAt else saved.finishedAt,
            items = byKey.values.sortedBy { it.label.lowercase() },
        )
    }

    suspend fun previous(context: Context): PriceSnapshot = withContext(Dispatchers.IO) {
        previousCache ?: read(File(dir(context), PREVIOUS)).also { previousCache = it }
    }

    /** Save a finished check; the old list becomes last month's. */
    suspend fun save(context: Context, snapshot: PriceSnapshot) = withContext(Dispatchers.IO) {
        val folder = dir(context)
        val current = File(folder, CURRENT)
        if (current.exists()) {
            val previous = File(folder, PREVIOUS)
            previous.delete()
            current.renameTo(previous)
            previousCache = null
        }
        val temp = File(folder, "$CURRENT.tmp")
        temp.writeText(json.encodeToString(snapshot))
        temp.renameTo(current)
        _current.value = snapshot
    }

    private fun read(file: File): PriceSnapshot =
        runCatching { json.decodeFromString<PriceSnapshot>(file.readText()) }.getOrDefault(PriceSnapshot())

    // ---- search -------------------------------------------------------------

    private val FILLER = setOf(
        "how", "much", "what", "whats", "the", "for", "are", "is", "does", "do", "cost", "costs",
        "price", "prices", "priced", "of", "a", "an", "at", "country", "supplies", "supply", "per",
        "each", "one", "some", "get", "me", "can", "you", "find", "check", "look", "up", "please",
        "pay", "would", "it", "be", "to", "buy", "in", "on", "from", "they", "them", "now", "currently",
    )

    /** Words to match on, singular, lower case: "Sleepers" and "sleeper" meet. */
    fun words(text: String): List<String> = Regex("[a-z0-9.]+")
        .findAll(text.lowercase(Locale.UK))
        .map { it.value.trim('.') }
        .filter { it.length >= 2 && it !in FILLER }
        .map { singular(it) }
        .toList()

    private fun singular(word: String): String = when {
        word.length > 4 && word.endsWith("ies") -> word.dropLast(3) + "y"
        word.length > 3 && word.endsWith("es") && (word.endsWith("shes") || word.endsWith("ches") || word.endsWith("xes")) -> word.dropLast(2)
        word.length > 3 && word.endsWith("s") && !word.endsWith("ss") -> word.dropLast(1)
        else -> word
    }

    /**
     * Items matching [query], best first. Every query word must appear in the
     * item's name, size or category; matches in the name rank highest.
     */
    fun search(items: List<SupplierPrice>, query: String, limit: Int = 20): List<SupplierPrice> {
        val wanted = words(query).distinct()
        if (wanted.isEmpty()) return emptyList()
        return items.mapNotNull { item ->
            val name = words(item.name).toSet()
            val size = words(item.size).toSet()
            val category = words(item.category).toSet()
            var score = 0
            for (word in wanted) {
                score += when {
                    word in name -> 3
                    name.any { it.startsWith(word) && word.length >= 4 } -> 2
                    word in size -> 2
                    word in category -> 1
                    else -> return@mapNotNull null
                }
            }
            // "Sleepers" means sleepers, not sleeper screws: the name's last word is what it is.
            if (words(item.name).lastOrNull() in wanted) score += 2
            item to score
        }
            .sortedWith(compareByDescending<Pair<SupplierPrice, Int>> { it.second }.thenBy { it.first.priceIncVat })
            .take(limit)
            .map { it.first }
    }

    /** Price moves of [minPercent]% or more since last month, biggest first. */
    fun changes(before: PriceSnapshot, after: PriceSnapshot, minPercent: Double = 1.0): List<PriceChange> {
        val old = before.items.associateBy { it.path + "|" + it.size }
        return after.items.mapNotNull { item ->
            val was = old[item.path + "|" + item.size] ?: return@mapNotNull null
            PriceChange(item, was.priceIncVat).takeIf { was.priceIncVat != item.priceIncVat && abs(it.percent) >= minPercent }
        }.sortedByDescending { abs(it.percent) }
    }

    // ---- answers ------------------------------------------------------------

    private val MONEY_WORDS = listOf(
        "owe", "owed", "owing", "earn", "earned", "made", "make", "invoice", "paid", "profit", "charge",
        "charged", "quote", "quoted", "bill", "billed", "turnover", "income", "spent", "spend", "rate",
        "hours", "hour", "job", "visit", "client",
    )

    private val ASKS = listOf(
        Regex("""^(?:hey |ok |so )?how much (?:is|are|do|does|for|would|will|'s)\b(.*)$"""),
        Regex("""^(?:what(?:'s| is| are)? (?:the )?)?(?:price|prices|cost|costs) (?:of|for|on)\b(.*)$"""),
        Regex("""^what (?:do|does|would|will) (.*?) cost\b.*$"""),
        Regex("""^(?:check|look up|find|get me|give me) (?:the )?(?:price|prices|cost) (?:of|for|on)\b(.*)$"""),
        Regex("""^(.*?) (?:price|prices)$"""),
    )

    /**
     * The material asked about in "how much are sleepers?", "price of bark",
     * "what does topsoil cost"; null when the sentence is about the business's
     * own money ("how much does Smith owe").
     */
    fun materialAsked(text: String): String? {
        val lower = text.lowercase(Locale.UK).trim().trimEnd('?', '.', '!').replace("’", "'")
        if (MONEY_WORDS.any { Regex("\\b$it\\b").containsMatchIn(lower) }) return null
        val thing = ASKS.firstNotNullOfOrNull { it.find(lower)?.groupValues?.get(1) }?.trim() ?: return null
        val cleaned = thing.removeSuffix(" cost").removeSuffix(" costs").trim()
        return cleaned.takeIf { words(it).isNotEmpty() }
    }

    private val SHOPPING = listOf(
        Regex("""^(?:can you |could you |please )?(?:find|get|search|look|check|compare)(?: me| up)?(?: for)?(?: the)? (?:best|cheapest|lowest|good|great|top)? ?(?:price|prices|deal|deals|offer|offers|cost|costs) (?:for|on|of) (.+)$"""),
        Regex("""^(?:where(?:'s| is)?|who) (?:can i |do i |should i |to |is )?(?:buy|get|sells?|find) (.+?)(?: cheapest| cheaply| for less| cheap)?$"""),
        Regex("""^(?:what(?:'s| is) )?(?:the )?(?:cheapest|best price for|best deal on|lowest price for) (.+)$"""),
        Regex("""^(?:find|search|shop) (?:around )?(?:for )?(?:cheap|cheapest) (.+)$"""),
        // Anywhere in the sentence: "can you tell me how much the cheapest
        // price is for hexaply", "what's the best deal going on bark".
        Regex("""\b(?:cheapest|best|lowest|good)\s+(?:price|prices|deal|deals|offer|offers)\s+(?:is |are |going |around |out there |online )*(?:for|on|of)\s+(.+)$"""),
        Regex("""\bhow much (?:is|are|do|does) (?:the )?cheapest (.+?)(?: cost| go for)?$"""),
        Regex("""\b(?:where|who)(?:'s| is)? (?:the )?cheapest (?:place )?(?:to buy |for |selling )?(.+)$"""),
    )

    /**
     * The item in "find me the best price for laurel hedging", "where can I buy
     * bark cheapest", "cheapest railway sleepers": a shopping search across the
     * web, not just the supplier list. Null otherwise.
     */
    fun shoppingFor(text: String): String? {
        val lower = text.lowercase(Locale.UK).trim().trimEnd('?', '.', '!').replace("’", "'")
        if (MONEY_WORDS.any { Regex("\\b$it\\b").containsMatchIn(lower) }) return null
        val item = SHOPPING.firstNotNullOfOrNull { it.find(lower)?.groupValues?.get(1) }?.trim()
            ?.removeSuffix(" online")?.removeSuffix(" uk")?.removeSuffix(" near me")?.trim()
            ?: return null
        return item.takeIf { words(it).isNotEmpty() }
    }

    private val DAY: DateTimeFormatter = DateTimeFormatter.ofPattern("d MMMM", Locale.UK)

    /** A short spoken/typed answer from [items] for [material], or null when nothing matches. */
    fun answer(snapshot: PriceSnapshot, material: String, zone: ZoneId = ZoneId.systemDefault()): String? {
        val found = search(snapshot.items, material, limit = 4)
        if (found.isEmpty()) return null
        val checked = DAY.format(Instant.ofEpochMilli(snapshot.finishedAt).atZone(zone))
        val lines = found.joinToString("; ") { "${it.label}, ${money(it.priceIncVat)}" }
        val more = search(snapshot.items, material, limit = 200).size - found.size
        val tail = if (more > 0) " There are $more more on the price list page." else ""
        return "At ${snapshot.supplier}, checked $checked, including VAT: $lines.$tail"
    }

    fun money(value: Double): String = "£" + String.format(Locale.UK, "%,.2f", value)
}
