package com.richomeless.forwarder

import java.util.regex.Pattern

/**
 * Finds the one-time code in an SMS, with the same rules as the Gboard OTP auto copy patch.
 *
 * A number is only a code when ALL of this holds:
 *  - the text has a code keyword (otp, verification, code, رمز, كود ...) and the number is at
 *    most [MAX_GAP] characters away from one;
 *  - it is not glued to letters (ABCD1234 is a national address short code), not part of a date,
 *    decimal or phone number, and not a year that has birth / expiry words around it;
 *  - it is not directly labelled as something else (postal code, building number, order number,
 *    amount, "valid until ...") and not directly followed by a unit (minutes, SAR, %, street);
 *  - 7 and 8 digit numbers also need a strong keyword (otp, verification, رمز التحقق ...), because
 *    a plain "code" next to a long number is usually an account or phone number.
 * Among the numbers left, the one closest to a keyword wins (earliest on a tie).
 */
object Otp {
    /** Farthest a code may be from its keyword, in characters. */
    private const val MAX_GAP = 24

    private const val FLAGS = Pattern.CASE_INSENSITIVE or Pattern.UNICODE_CASE

    private const val NOT_LATIN_BEFORE = "(?<![A-Za-z])"
    private const val ARABIC_LETTER = "\\u0621-\\u064A"

    /** Keywords that only ever mean a verification code. */
    private val STRONG: Pattern = Pattern.compile(
        NOT_LATIN_BEFORE + "(?:otp|one[\\s-]?time\\s*(?:pass(?:word|code)?|pin|code)"
            + "|passcode|security\\s*code|verification(?:\\s*(?:code|number|pin))?"
            + "|confirmation\\s*code|auth(?:entication)?\\s*code|log[\\s-]?in\\s*code"
            + "|sign[\\s-]?in\\s*code|2fa|two[\\s-]?factor)(?![A-Za-z])"
            + "|رمز\\s*(?:ال)?(?:تحقق|تأكيد|تاكيد|دخول|أمان|امان|مرور|سري)"
            + "|(?:ال)?تحقق"
            + "|كلمة\\s*(?:ال)?(?:سر|مرور)|كلمه\\s*(?:ال)?(?:سر|مرور)"
            + "|باس?كود|(?:رقم|كود)\\s*(?:ال)?(?:تحقق|تأكيد|تاكيد)", FLAGS
    )

    /** Keywords that often mean a verification code but can mean something else. */
    private val WEAK: Pattern = Pattern.compile(
        NOT_LATIN_BEFORE + "(?:(?<!promo\\s)(?<!coupon\\s)(?<!discount\\s)(?<!referral\\s)"
            + "(?<!invite\\s)(?<!zip\\s)(?<!postal\\s)(?<!post\\s)(?<!area\\s)(?<!country\\s)"
            + "(?<!dial\\s)(?<!qr\\s)(?<!bar\\s)(?<!source\\s)(?<!mail\\s)(?<!gift\\s)"
            + "(?<!voucher\\s)(?<!tracking\\s)code|pin)(?![A-Za-z])|رمز|كود", FLAGS
    )

    /** Marketing text: a plain "code" there is a promo code, not a verification code. */
    private val PROMO: Pattern = Pattern.compile(
        "(?<![A-Za-z])(?:promo(?:tion)?|coupon|discount|voucher|sale|offers?)(?![A-Za-z])"
            + "|%\\s*off|خصم|كوبون|قسيمة|عرض|عروض", FLAGS
    )

    /** What a number right after this label is NOT a code: address parts and ids. */
    private val LABEL_BEFORE: Pattern = Pattern.compile(
        NOT_LATIN_BEFORE + "(?:postal\\s*code|post\\s*code|zip(?:\\s*code)?|p\\.?\\s?o\\.?\\s?box"
            + "|box\\s*(?:no|number|#)|mailbox|flat|apartment|apt|suite|floor|building|bldg"
            + "|street|road|avenue|national\\s*address|short\\s*address"
            + "|additional\\s*(?:number|no)|unit"
            + "|order|booking|reservation|tracking|invoice|reference|ref|ticket|account|iban"
            + "|card|shipment|waybill|customer|amount|total|balance|sar|sr|usd|aed|kwd|egp|\\$|€|£|ريال|ر\\.\\s?س"
            + "|رقم\\s*(?:ال)?(?:منزل|عمارة|شقة|مبنى|شارع|صندوق|وحدة|إضافي|اضافي)"
            + "|(?:ال)?رقم\\s*(?:ال)?(?:إضافي|اضافي|مختصر)"
            + "|صندوق\\s*(?:ال)?بريد|(?:ال)?رمز\\s*(?:ال)?بريدي|(?:ال)?عنوان\\s*(?:ال)?وطني"
            + "|(?:ال)?طلب|(?:ال)?حجز|(?:ال)?تتبع|(?:ال)?فاتورة|(?:ال)?مرجع|(?:ال)?حساب"
            + "|(?:ال)?بطاقة|(?:ال)?تذكرة|(?:ال)?شحنة|(?:ال)?عميل|(?:ال)?مبلغ|(?:ال)?رصيد)"
            + "(?:\\s*(?:no\\.?|number|num|id|code|#|رقم|الرقم|كود))?\\s*[:#：\\-]?\\s*"
            + "(?:(?:is|was|هو|هي)\\s*)?$", FLAGS
    )

    /** "valid until 1234", "expires 5678": the number is a time, not a code. */
    private val EXPIRY_BEFORE: Pattern = Pattern.compile(
        NOT_LATIN_BEFORE + "(?:until|till|before|due|expires?(?:\\s*(?:at|on|in))?"
            + "|valid\\s*(?:until|till|for)|حتى|لغاية|قبل|ينتهي(?:\\s*في)?"
            + "|صالح\\s*(?:حتى|لمدة))\\s*[:#：\\-]?\\s*$", FLAGS
    )

    /** "... is 482913" / "... هو 4829" / "...: 4829": the number answers the sentence before it. */
    private val LEADS_IN: Pattern = Pattern.compile(
        "(?:(?<![A-Za-z])(?:is|was|are)|هو|هي|[:：])\\s*$", FLAGS
    )

    /** A unit right after the number: 1500 SAR, 5000 minutes, 1234 Main street. */
    private val UNIT_AFTER: Pattern = Pattern.compile(
        "\\s*(?:%|\\$|€|£|ريال|ر\\.\\s?س|sar|sr|usd|aed|kwd|egp|درهم|دينار|جنيه"
            + "|min(?:ute)?s?|mins?|hours?|hrs?|sec(?:ond)?s?|days?"
            + "|دقيقة|دقيقه|دقائق|دقايق|ساعة|ساعه|ساعات|ثانية|ثواني|يوم|أيام|ايام"
            + "|street|st|road|rd|avenue|ave|شارع|طريق|حي)"
            + "(?![A-Za-z" + ARABIC_LETTER + "])", FLAGS
    )

    /** Words around a 4 digit number that make it a year, not a code. */
    private val YEAR_CONTEXT: Pattern = Pattern.compile(
        "(?:year|years|until|valid|expir\\w*|since|deadline|copyright|©|edition"
            + "|birth|born|dob|d\\.o\\.b|age"
            + "|سنة|سنوات|حتى|لغاية|صالح|صلاحية|ينتهي|انتهاء|حقوق"
            + "|ميلاد|مواليد|تاريخ|عمر|هجري)", FLAGS
    )

    private val CONTIGUOUS: Pattern = Pattern.compile(
        "(?<![0-9A-Za-z])([0-9]{4,8})(?![0-9A-Za-z])"
    )

    /** 482 913, 482-913, 1234-5678 (two equal groups). */
    private val GROUPED: Pattern = Pattern.compile(
        "(?<![0-9A-Za-z]|[0-9][ \\-])([0-9]{3,4})[ \\-]([0-9]{3,4})(?![0-9A-Za-z]|[ \\-][0-9])"
    )

    /** 4 8 2 9 1 3 */
    private val SPACED: Pattern = Pattern.compile(
        "(?<![0-9A-Za-z])([0-9])(?:\\s+[0-9]){3,7}(?![0-9A-Za-z])"
    )

    private class Candidate(val value: String, val start: Int, val dist: Int)

    /** The code in the text, or null when there is none. */
    fun extract(raw: String?): String? {
        if (raw.isNullOrEmpty()) return null
        val text = normalizeDigits(raw)

        val strong = spans(STRONG, text)
        val weak = spans(WEAK, text)
        if (strong.isEmpty() && weak.isEmpty()) return null
        if (strong.isEmpty() && PROMO.matcher(text).find()) return null

        val found = ArrayList<Candidate>()
        val taken = ArrayList<IntArray>()

        val grouped = GROUPED.matcher(text)
        while (grouped.find()) {
            val a = grouped.group(1)
            val b = grouped.group(2)
            if (a.length != b.length) continue
            consider(text, grouped.start(), grouped.end(), a + b, false, strong, weak, found, taken)
        }

        val spaced = SPACED.matcher(text)
        while (spaced.find()) {
            val digits = digitsOnly(spaced.group())
            if (digits.length < 4 || digits.length > 8) continue
            consider(text, spaced.start(), spaced.end(), digits, false, strong, weak, found, taken)
        }

        val plain = CONTIGUOUS.matcher(text)
        while (plain.find()) {
            consider(text, plain.start(), plain.end(), plain.group(1), true, strong, weak, found, taken)
        }

        if (found.isEmpty()) return null
        found.sortWith(compareBy<Candidate> { it.dist }.thenBy { it.start })
        return found[0].value
    }

    private fun consider(
        text: String, start: Int, end: Int, value: String, contiguous: Boolean,
        strong: List<IntArray>, weak: List<IntArray>,
        found: MutableList<Candidate>, taken: MutableList<IntArray>
    ) {
        if (overlaps(taken, start, end)) return
        taken.add(intArrayOf(start, end))

        val before = sentencePrefix(text, start)
        val strongDist = nearest(strong, start, end)
        val weakDist = nearest(weak, start, end)
        var dist = minOf(strongDist, weakDist)
        // "Your OTP for the payment of SAR 150 at X is 482913": far from the keyword, but the
        // number is what the sentence that starts with the keyword says it is.
        val answers = LEADS_IN.matcher(before).find() && STRONG.matcher(before).find()
        if (dist > MAX_GAP) {
            if (!answers) return
            dist = MAX_GAP
        }
        if (value.length >= 7 && strongDist > MAX_GAP && !answers) return
        if (looksLikeDateOrDecimal(text, start, end)) return
        if (contiguous && value.length == 4 && isYear(value) && hasYearContext(text, start, end)) return
        if (value.length == 8 && looksLikeCompactDate(value)) return
        if (looksLikePhone(text, start, end)) return
        if (UNIT_AFTER.matcher(text).region(end, text.length).lookingAt()) return
        if (EXPIRY_BEFORE.matcher(before).find()) return
        if (isLabelledAsSomethingElse(before)) return
        found.add(Candidate(value, start, dist))
    }

    /**
     * True when the words right before the number label it as an address part, id or amount.
     * "verification code for the national address is 4829" still counts as a code: a strong
     * keyword earlier in the sentence, with no digits between it and the label, wins.
     */
    private fun isLabelledAsSomethingElse(before: String): Boolean {
        val tail = if (before.length > 48) before.substring(before.length - 48) else before
        val label = LABEL_BEFORE.matcher(tail)
        if (!label.find()) return false
        val ahead = before.substring(0, before.length - (tail.length - label.start()))
        return !(STRONG.matcher(ahead).find() && !hasDigit(ahead))
    }

    /** The text of the sentence before the number (a dot, "!", "?" or a new line ends one). */
    private fun sentencePrefix(text: String, start: Int): String {
        val from = maxOf(0, start - 160)
        var begin = from
        var i = start - 1
        while (i >= from) {
            val c = text[i]
            if (c == '.' || c == '!' || c == '?' || c == '؟' || c == '\n') {
                // A dot inside a number or an abbreviation (p.o.) does not end the sentence.
                if (c == '.' && i + 1 < text.length && text[i + 1].isDigit()) {
                    i--
                    continue
                }
                begin = i + 1
                break
            }
            i--
        }
        return text.substring(begin, start)
    }

    private fun looksLikeDateOrDecimal(t: String, s: Int, e: Int): Boolean {
        if (s >= 2 && isDateSeparator(t[s - 1]) && t[s - 2].isDigit()) return true
        return e + 1 < t.length && isDateSeparator(t[e]) && t[e + 1].isDigit()
    }

    private fun isDateSeparator(c: Char): Boolean =
        c == '/' || c == '.' || c == ':' || c == '-' || c == ','

    private fun looksLikeCompactDate(v: String): Boolean {
        val year = v.substring(0, 4).toInt()
        val month = v.substring(4, 6).toInt()
        val day = v.substring(6, 8).toInt()
        return year in 1900..2100 && month in 1..12 && day in 1..31
    }

    private fun isYear(v: String): Boolean = v.toInt() in 1900..2100

    private fun hasYearContext(t: String, s: Int, e: Int): Boolean {
        val from = maxOf(0, s - 20)
        val to = minOf(t.length, e + 15)
        return YEAR_CONTEXT.matcher(t.substring(from, to)).find()
    }

    /** Digits (3 or more) right next to the number, across spaces and dashes: part of a phone. */
    private fun looksLikePhone(t: String, s: Int, e: Int): Boolean {
        var i = s - 1
        if (i >= 0 && (t[i] == ' ' || t[i] == '-' || t[i] == '(')) {
            while (i >= 0 && (t[i] == ' ' || t[i] == '-' || t[i] == '(')) i--
            var run = 0
            while (i >= 0 && t[i].isDigit()) {
                run++
                i--
            }
            if (run >= 3) return true
        }
        var j = e
        if (j < t.length && (t[j] == ' ' || t[j] == '-' || t[j] == ')')) {
            while (j < t.length && (t[j] == ' ' || t[j] == '-' || t[j] == ')')) j++
            var run = 0
            while (j < t.length && t[j].isDigit()) {
                run++
                j++
            }
            return run >= 3
        }
        return false
    }

    private fun spans(pattern: Pattern, text: String): List<IntArray> {
        val list = ArrayList<IntArray>()
        val m = pattern.matcher(text)
        while (m.find()) list.add(intArrayOf(m.start(), m.end()))
        return list
    }

    private fun overlaps(taken: List<IntArray>, s: Int, e: Int): Boolean =
        taken.any { s < it[1] && e > it[0] }

    /** Characters between the number and the closest keyword (0 when they touch). */
    private fun nearest(hints: List<IntArray>, s: Int, e: Int): Int {
        var best = Int.MAX_VALUE
        for (h in hints) {
            val gap = maxOf(0, maxOf(h[0] - e, s - h[1]))
            if (gap < best) best = gap
        }
        return best
    }

    private fun hasDigit(s: String): Boolean = s.any { it.isDigit() }

    private fun digitsOnly(s: String): String = s.filter { it in '0'..'9' }

    /** Arabic-Indic and Persian digits become 0-9, one char for one char. */
    private fun normalizeDigits(s: String): String {
        val chars = s.toCharArray()
        for (i in chars.indices) {
            val c = chars[i]
            if (c in '٠'..'٩') chars[i] = '0' + (c - '٠')
            else if (c in '۰'..'۹') chars[i] = '0' + (c - '۰')
        }
        return String(chars)
    }
}
