package com.billbuddy.app

import com.google.mlkit.vision.text.Text
import java.text.SimpleDateFormat
import java.util.*
import kotlin.math.max

data class ParsedReceipt(
    val rawText: String,
    val reconstructedText: String,
    val title: String?,
    val totalAmount: Double?,
    val date: Date?,
    val suggestedCategory: Category?
)

object ReceiptParser {

    fun parse(visionText: Text, availableCategories: List<Category>): ParsedReceipt {
        val reconstructedRows = reconstructRows(visionText)
        val reconstructedText = reconstructedRows.joinToString("\n")

        val title = extractTitle(reconstructedRows)
        val totalAmount = extractTotalAmount(reconstructedRows)
        val date = extractDate(reconstructedRows)
        val suggestedCategory = suggestCategory(title, reconstructedText, availableCategories)

        return ParsedReceipt(
            rawText = visionText.text,
            reconstructedText = reconstructedText,
            title = title,
            totalAmount = totalAmount,
            date = date,
            suggestedCategory = suggestedCategory
        )
    }

    /**
     * Reconstructs horizontal rows using ML Kit bounding boxes so split left/right
     * receipt columns (e.g., "TOTAL" on the left, "485.00" on the right) merge into one line.
     */
    private fun reconstructRows(visionText: Text): List<String> {
        val allLines = visionText.textBlocks
            .flatMap { it.lines }
            .filter { it.text.isNotBlank() && it.boundingBox != null }
            .sortedBy { it.boundingBox!!.centerY() }

        if (allLines.isEmpty()) {
            return visionText.text.lines().map { it.trim() }.filter { it.isNotEmpty() }
        }

        val rows = mutableListOf<MutableList<Text.Line>>()

        for (line in allLines) {
            val box = line.boundingBox!!
            val lineCenterY = box.centerY()
            val tolerance = max(box.height() * 0.6f, 12f)

            val matchingRow = rows.lastOrNull()?.takeIf { currentRow ->
                val rowAvgY = currentRow.map { it.boundingBox!!.centerY() }.average()
                kotlin.math.abs(lineCenterY - rowAvgY) <= tolerance
            }

            if (matchingRow != null) {
                matchingRow.add(line)
            } else {
                rows.add(mutableListOf(line))
            }
        }

        return rows.map { rowLines ->
            rowLines.sortedBy { it.boundingBox!!.left }
                .joinToString("   ") { it.text.trim() }
        }
    }

    /**
     * Extracts the merchant/store name from the top section while ignoring BIR/POS boilerplate.
     */
    private fun extractTitle(rows: List<String>): String? {
        val headerCandidates = rows.take(10)

        for (row in headerCandidates) {
            // Take the left-most segment if a header row has multiple columns
            val primarySegment = row.split("   ").first().trim()
            val lower = primarySegment.lowercase(Locale.US)

            if (shouldSkipHeaderLine(lower, primarySegment)) continue

            val cleaned = primarySegment
                .replace(Regex("""\s+"""), " ")
                .trim(' ', '-', ':', '*', '#')

            if (cleaned.length in 3..40) {
                return cleaned.take(35)
            }
        }
        return null
    }

    private fun shouldSkipHeaderLine(lower: String, raw: String): Boolean {
        val noiseKeywords = listOf(
            "vat", "tin", "min:", "min ", "sn:", "s/n", "serial", "ptu",
            "accreditation", "permit", "official receipt", "sales invoice",
            "collection receipt", "acknowledgement", "pos ", "pos#",
            "terminal", "cashier", "staff", "server", "trans#", "tr#",
            "or#", "si#", "inv#", "tel", "phone", "cel", "mobile",
            "www.", "http", ".com", ".ph", "address", "street", "st.",
            "ave", "blvd", "brgy", "barangay", "city", "metro manila",
            "quezon", "makati", "taguig", "pasig", "mandaluyong", "cebu",
            "davao", "floor", "flr", "bldg", "thank", "visit", "welcome",
            "₱", "php", "peso"
        )

        if (noiseKeywords.any { lower.contains(it) }) return true
        if (lower.contains(Regex("""\d{4,}"""))) return true
        if (lower.startsWith("p ") || lower.startsWith("p.")) return true
        if (raw.length < 3 || raw.length > 45) return true

        val letterCount = raw.count { it.isLetter() }
        if (letterCount < 3) return true

        return false
    }

    /**
     * Scores candidate monetary rows to pick the true bill total and avoid
     * Cash Tendered, Change/Sukli, Subtotals, and VAT breakdowns.
     */
    private fun extractTotalAmount(rows: List<String>): Double? {
        data class ScoredAmount(val amount: Double, val score: Double)

        val candidates = mutableListOf<ScoredAmount>()

        for (i in rows.indices) {
            val row = rows[i]
            val lower = row.lowercase(Locale.US)
            val prevLower = if (i > 0) rows[i - 1].lowercase(Locale.US) else ""

            val amountsInRow = extractAllAmounts(row)
            if (amountsInRow.isEmpty()) continue

            // Rightmost amount on a row is the line total (avoids unit prices like "2 x 50.00  100.00")
            val amount = amountsInRow.last()
            var score = (i.toDouble() / max(rows.size, 1)) * 15.0

            val context = if (amountsInRow.size == 1 && row.replace(Regex("""[0-9.,₱PhpPHP\s:-]"""), "").isEmpty()) {
                "$prevLower $lower"
            } else {
                lower
            }

            // Strong positive indicators
            when {
                context.contains("grand total") ||
                        context.contains("total amount due") ||
                        context.contains("total due") ||
                        context.contains("net amount due") -> score += 110.0

                context.contains("amount due") ||
                        context.contains("total sales") ||
                        context.contains("balance due") ||
                        context.contains("total php") -> score += 95.0

                context.contains("total") &&
                        !context.contains("subtotal") &&
                        !context.contains("sub-total") &&
                        !context.contains("sub total") &&
                        !context.contains("total item") &&
                        !context.contains("total qty") &&
                        !context.contains("total quantity") -> score += 85.0
            }

            // Formatting confidence
            if (row.contains("₱") || lower.contains("php")) score += 10.0
            if (Regex("""\.\s*\d{2}\b""").containsMatchIn(row)) score += 15.0

            // Strong negative filters for non-bill totals
            if (context.contains("change") || context.contains("sukli")) score -= 160.0
            if (context.contains("cash") || context.contains("tendered")) score -= 130.0
            if (context.contains("vatable") ||
                context.contains("vat exempt") ||
                context.contains("vat-exempt") ||
                context.contains("zero rated") ||
                context.contains("zero-rated") ||
                context.contains("12% vat") ||
                context.contains("vat amt") ||
                context.contains("vat amount") ||
                context.contains("less vat")
            ) {
                score -= 110.0
            }
            if (context.contains("subtotal") || context.contains("sub-total") || context.contains("sub total")) {
                score -= 85.0
            }
            if (context.contains("discount") ||
                context.contains("senior") ||
                context.contains("pwd") ||
                context.contains("points") ||
                context.contains("savings")
            ) {
                score -= 95.0
            }

            candidates.add(ScoredAmount(amount, score))
        }

        return candidates
            .filter { it.score > 0.0 }
            .maxByOrNull { it.score }
            ?.amount
    }

    private fun extractAllAmounts(line: String): List<Double> {
        val results = mutableListOf<Double>()

        // Match currency-prefixed or 2-decimal monetary amounts (avoids matching years/IDs)
        val regex = Regex("""(?:[₱P]|PHP)?\s*([0-9]{1,3}(?:,[0-9]{3})+|[0-9]+)\.\s*([0-9]{2})\b""", RegexOption.IGNORE_CASE)
        for (match in regex.findAll(line)) {
            val whole = match.groupValues[1].replace(",", "")
            val cents = match.groupValues[2]
            val value = "$whole.$cents".toDoubleOrNull()
            if (value != null && value in 1.0..500000.0) {
                results.add(value)
            }
        }

        if (results.isEmpty()) {
            val currencyWholeRegex = Regex("""(?:₱|PHP)\s*([0-9]{1,3}(?:,[0-9]{3})+|[0-9]+)\b""", RegexOption.IGNORE_CASE)
            for (match in currencyWholeRegex.findAll(line)) {
                val value = match.groupValues[1].replace(",", "").toDoubleOrNull()
                if (value != null && value in 1.0..500000.0) {
                    results.add(value)
                }
            }
        }

        return results
    }

    /**
     * Extracts the transaction date printed on the receipt.
     */
    private fun extractDate(rows: List<String>): Date? {
        val currentYear = Calendar.getInstance().get(Calendar.YEAR)

        val dateExtractors: List<Pair<Regex, List<String>>> = listOf(
            // 2026-11-30 or 2026/11/30
            Regex("""\b(20\d{2}[-/]\d{1,2}[-/]\d{1,2})\b""") to listOf("yyyy-MM-dd", "yyyy/MM/dd"),
            // Nov 30, 2026 or November 30, 2026
            Regex("""\b([A-Za-z]{3,9}\s+\d{1,2},?\s+20\d{2})\b""") to listOf("MMM dd, yyyy", "MMM dd yyyy", "MMMM dd, yyyy", "MMMM dd yyyy"),
            // 30-Nov-2026 or 30 Nov 2026
            Regex("""\b(\d{1,2}[-\s][A-Za-z]{3,9}[-\s]20\d{2})\b""") to listOf("dd-MMM-yyyy", "dd MMM yyyy"),
            // 11/30/2026 or 30/11/2026 or 11-30-2026
            Regex("""\b(\d{1,2}[-/]\d{1,2}[-/]20\d{2})\b""") to listOf("MM/dd/yyyy", "dd/MM/yyyy", "MM-dd-yyyy", "dd-MM-yyyy"),
            // 11/30/26 or 11-30-26
            Regex("""\b(\d{1,2}[-/]\d{1,2}[-/]\d{2})\b""") to listOf("MM/dd/yy", "dd/MM/yy", "MM-dd-yy", "dd-MM-yy")
        )

        for (row in rows) {
            val lower = row.lowercase(Locale.US)
            if (lower.contains("exp") || lower.contains("valid") || lower.contains("birth")) continue

            for ((regex, formats) in dateExtractors) {
                val match = regex.find(row) ?: continue
                val dateStr = match.groupValues[1]

                for (pattern in formats) {
                    try {
                        val sdf = SimpleDateFormat(pattern, Locale.US).apply {
                            isLenient = false
                        }
                        val parsed = sdf.parse(dateStr) ?: continue
                        val cal = Calendar.getInstance().apply { time = parsed }
                        val year = cal.get(Calendar.YEAR)
                        if (year in 2020..(currentYear + 1)) {
                            return parsed
                        }
                    } catch (_: Exception) {
                        // Try next format
                    }
                }
            }
        }
        return null
    }

    /**
     * Matches merchant/item keywords against the user's available database categories.
     */
    private fun suggestCategory(
        title: String?,
        reconstructedText: String,
        categories: List<Category>
    ): Category? {
        if (categories.isEmpty()) return null

        val haystack = "${title.orEmpty()} $reconstructedText".lowercase(Locale.US)

        val keywordGroups = listOf(
            listOf("food", "dining", "meal", "restaurant") to listOf(
                "jollibee", "mcdo", "mcdonald", "chowking", "mang inasal", "greenwich",
                "kfc", "starbucks", "coffee", "cafe", "milk tea", "bakery", "bread",
                "restaurant", "resto", "grill", "kitchen", "burger", "pizza", "chicken",
                "rice", "meal", "latte", "diner", "bistro", "samgyup", "ramen", "sushi",
                "donut", "dunkin", "krispy kreme", "max's", "kenny rogers", "tokyo tokyo",
                "bonchon", "army navy", "wendy", "burger king", "popeyes", "subway"
            ),
            listOf("grocer", "food", "supermarket") to listOf(
                "supermarket", "grocery", "puregold", "robinsons supermarket",
                "sm supermarket", "savemore", "hypermarket", "s&r", "landers",
                "alfamart", "alfa mart", "7-eleven", "7 eleven", "ministop",
                "uncle john", "familymart", "lawson", "allday", "waltermart", "shopwise"
            ),
            listOf("transport", "travel", "commute", "fuel") to listOf(
                "grab", "angkas", "joyride", "move it", "taxi", "petron", "shell",
                "caltex", "unioil", "seaoil", "cleanfuel", "phoenix", "fuel",
                "gasoline", "diesel", "unleaded", "parking", "toll", "autosweep",
                "easytrip", "lrt", "mrt", "bus", "fare", "beep"
            ),
            listOf("health", "medical", "pharmacy") to listOf(
                "mercury drug", "watsons", "southstar", "rose pharmacy", "generika",
                "the generics", "pharmacy", "drugstore", "hospital", "clinic",
                "medical", "dental", "medicine", "vitamin", "tablet", "capsule"
            ),
            listOf("utilit", "bill") to listOf(
                "meralco", "maynilad", "manila water", "pldt", "globe", "smart",
                "converge", "dito", "internet", "electric", "water", "load", "prepaid"
            ),
            listOf("entertain", "leisure", "game") to listOf(
                "cinema", "movie", "ticket", "timezone", "quantum", "arcade",
                "spotify", "netflix", "steam", "playstation", "nintendo"
            ),
            listOf("shop", "retail", "cloth") to listOf(
                "uniqlo", "h&m", "zara", "department store", "sm store",
                "national book store", "fully booked", "miniso", "daiso",
                "ace hardware", "true value", "handyman", "ikea", "decathlon"
            )
        )

        for ((categoryHints, merchantKeywords) in keywordGroups) {
            if (merchantKeywords.any { haystack.contains(it) }) {
                val matchedCategory = categories.firstOrNull { cat ->
                    val catLower = cat.name.lowercase(Locale.US)
                    categoryHints.any { hint -> catLower.contains(hint) }
                }
                if (matchedCategory != null) {
                    return matchedCategory
                }
            }
        }

        return null
    }
}