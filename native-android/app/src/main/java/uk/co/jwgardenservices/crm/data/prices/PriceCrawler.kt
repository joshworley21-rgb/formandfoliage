package uk.co.jwgardenservices.crm.data.prices

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import uk.co.jwgardenservices.crm.core.CrashLog
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * Walks the supplier's site and builds the price list. A full walk is roughly
 * 400 category pages and 2,000 product pages, so it runs in slices of a few
 * minutes (a background job's limit), saving where it got to after every page
 * and carrying on in the next slice. One page at a time with a pause between,
 * so the supplier's site never notices it.
 */
object PriceCrawler {

    private const val TAG = "PriceCrawler"
    private const val STATE = "crawl.json"
    private const val PAUSE_MS = 400L
    private const val MAX_FAILURES = 60
    private const val USER_AGENT = "FormAndFoliage-PriceList/1.0 (monthly price check)"

    @Serializable
    data class State(
        val startedAt: Long,
        val categories: List<String>,
        val products: List<String>,
        val seen: Set<String> = emptySet(),
        val items: List<SupplierPrice> = emptyList(),
        val pagesRead: Int = 0,
        val failures: Int = 0,
    )

    sealed interface Progress {
        data object Idle : Progress
        data class Running(val pagesRead: Int, val pricesFound: Int, val pagesLeft: Int) : Progress
    }

    private val _progress = MutableStateFlow<Progress>(Progress.Idle)
    val progress: StateFlow<Progress> = _progress.asStateFlow()

    private val json = Json { ignoreUnknownKeys = true }
    private val client = OkHttpClient.Builder()
        .dns(uk.co.jwgardenservices.crm.core.FallbackDns)
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()

    private fun stateFile(context: Context) =
        File(File(context.applicationContext.filesDir, "prices").apply { mkdirs() }, STATE)

    fun inProgress(context: Context): Boolean = stateFile(context).exists()

    /** Prices found so far by a check still running, and when it started; null with none under way. */
    fun partial(context: Context): Pair<Long, List<SupplierPrice>>? =
        readState(stateFile(context))?.let { it.startedAt to it.items }

    /** Throws away a half-finished walk, so the next one starts from the top. */
    fun reset(context: Context) {
        stateFile(context).delete()
        _progress.value = Progress.Idle
    }

    /**
     * Read pages for up to [budgetMs]. Returns the finished list when the walk is
     * complete, or null when there is more to do in the next slice.
     */
    suspend fun runSlice(context: Context, budgetMs: Long): PriceSnapshot? = withContext(Dispatchers.IO) {
        val file = stateFile(context)
        var state = readState(file) ?: State(
            startedAt = System.currentTimeMillis(),
            categories = SupplierParser.DEPARTMENTS,
            products = emptyList(),
        )
        val stopAt = System.currentTimeMillis() + budgetMs
        val seen = state.seen.toMutableSet()
        val categories = ArrayDeque(state.categories)
        val products = ArrayDeque(state.products)
        val items = state.items.toMutableList()
        var pagesRead = state.pagesRead
        var failures = state.failures

        fun publish() {
            _progress.value = Progress.Running(pagesRead, items.size, categories.size + products.size)
        }

        fun save() {
            state = state.copy(
                categories = categories.toList(),
                products = products.toList(),
                seen = seen,
                items = items,
                pagesRead = pagesRead,
                failures = failures,
            )
            val temp = File(file.parentFile, "$STATE.tmp")
            temp.writeText(json.encodeToString(state))
            temp.renameTo(file)
        }

        publish()
        try {
        while (isActive && System.currentTimeMillis() < stopAt && (categories.isNotEmpty() || products.isNotEmpty())) {
            // Products as soon as they're found, so prices start counting up
            // straight away (reading every category first showed "0 prices"
            // for the first 170-odd pages and looked broken).
            val fromCategories = products.isEmpty()
            val path = if (fromCategories) categories.removeFirst() else products.removeFirst()
            if (!seen.add(path)) continue
            val html = try {
                fetch(path)
            } catch (error: Exception) {
                failures++
                CrashLog.note(context, TAG, "page failed ($path): ${error.message}")
                if (failures >= MAX_FAILURES) {
                    CrashLog.note(context, TAG, "too many failures; stopping this month's check")
                    reset(context)
                    return@withContext null
                }
                // Try it again at the end of the queue.
                seen.remove(path)
                if (fromCategories) categories.addLast(path) else products.addLast(path)
                save()
                delay(PAUSE_MS * 5)
                continue
            }
            pagesRead++
            if (fromCategories) {
                SupplierParser.categoryLinks(html, path).filter { it !in seen }.forEach(categories::addLast)
                SupplierParser.productLinks(html).filter { it !in seen && it !in products }.forEach(products::addLast)
            } else {
                val found = SupplierParser.productPrices(html, path, System.currentTimeMillis())
                items += found
                // Each size has its own page, all showing the same table: read it once.
                found.forEach { seen += it.path }
            }
            if (pagesRead % 10 == 0 || (!fromCategories && pagesRead % 3 == 0)) save()
            publish()
            delay(PAUSE_MS)
        }
        } catch (stopped: kotlinx.coroutines.CancellationException) {
            // Android stopped the job (Wi-Fi lost, battery saver): keep every page read so far.
            runCatching { save() }
            throw stopped
        }
        if (categories.isEmpty() && products.isEmpty()) {
            file.delete()
            _progress.value = Progress.Idle
            val unique = items.distinctBy { it.path + "|" + it.size }.sortedBy { it.label.lowercase() }
            CrashLog.note(context, TAG, "price list finished: ${unique.size} prices from $pagesRead pages")
            PriceSnapshot(finishedAt = System.currentTimeMillis(), items = unique)
        } else {
            save()
            null
        }
    }

    private fun readState(file: File): State? =
        if (!file.exists()) null else runCatching { json.decodeFromString<State>(file.readText()) }.getOrNull()

    private fun fetch(path: String): String {
        val request = Request.Builder()
            .url(SupplierParser.BASE + path.removePrefix("/"))
            .header("User-Agent", USER_AGENT)
            .build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
            return response.body?.string() ?: throw IOException("empty page")
        }
    }
}
