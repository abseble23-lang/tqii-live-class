package com.tqii.liveclass

/** Names as the Bangla voice should say them. Nothing here changes the name kept in the database. */
object Say {
    /** Common names whose English spelling does not tell the sound. */
    private val KNOWN = mapOf(
        "md" to "মোহাম্মদ", "mst" to "মোসাম্মত", "mosammat" to "মোসাম্মত", "mohd" to "মোহাম্মদ", "mohammad" to "মোহাম্মদ", "mohammed" to "মোহাম্মদ",
        "muhammad" to "মুহাম্মদ", "muhammed" to "মুহাম্মদ", "mohamed" to "মোহাম্মদ", "sk" to "শেখ", "sheikh" to "শেখ", "shaikh" to "শেখ", "syed" to "সৈয়দ", "sayed" to "সৈয়দ",
        "abdullah" to "আব্দুল্লাহ", "abdulla" to "আব্দুল্লাহ", "abdur" to "আব্দুর", "abdul" to "আব্দুল", "rahman" to "রহমান", "rahim" to "রহিম", "karim" to "করিম",
        "ahmed" to "আহমেদ", "ahmad" to "আহমাদ", "islam" to "ইসলাম", "hossain" to "হোসাইন", "hossen" to "হোসেন", "hosen" to "হোসেন", "hussain" to "হুসাইন", "hasan" to "হাসান", "hassan" to "হাসান",
        "ali" to "আলী", "khan" to "খান", "chowdhury" to "চৌধুরী", "choudhury" to "চৌধুরী", "akter" to "আক্তার", "aktar" to "আক্তার", "akhter" to "আক্তার", "akhtar" to "আখতার",
        "begum" to "বেগম", "khatun" to "খাতুন", "sultana" to "সুলতানা", "jahan" to "জাহান", "bin" to "বিন", "ibn" to "ইবনে", "ibne" to "ইবনে", "binte" to "বিনতে", "bint" to "বিনতে",
        "fatima" to "ফাতিমা", "fatema" to "ফাতেমা", "ayesha" to "আয়েশা", "aisha" to "আয়েশা", "khadija" to "খাদিজা", "maryam" to "মারইয়াম", "mariam" to "মারইয়াম",
        "maisha" to "মাইশা", "raisa" to "রাইসা", "sara" to "সারা", "sarah" to "সারা", "hafsa" to "হাফসা", "safa" to "সাফা", "marwa" to "মারওয়া", "nusrat" to "নুসরাত", "tasnim" to "তাসনিম", "tasneem" to "তাসনিম",
        "zara" to "জারা", "jara" to "জারা", "nazmul" to "নাজমুল", "najmul" to "নাজমুল", "rafiqul" to "রফিকুল", "rofiqul" to "রফিকুল", "shahidul" to "শহীদুল", "shahidullah" to "শহীদুল্লাহ", "shahidulla" to "শহীদুল্লাহ",
        "saiful" to "সাইফুল", "shariful" to "শরীফুল", "ariful" to "আরিফুল", "arif" to "আরিফ", "irfan" to "ইরফান", "adnan" to "আদনান", "arafat" to "আরাফাত", "yusuf" to "ইউসুফ", "yousuf" to "ইউসুফ", "yunus" to "ইউনুস",
        "ibrahim" to "ইব্রাহিম", "ismail" to "ইসমাইল", "umar" to "উমর", "omar" to "ওমর", "usman" to "উসমান", "uthman" to "উসমান", "uzair" to "উজাইর", "zubair" to "জুবাইর", "jubayer" to "জুবায়ের",
        "talha" to "তালহা", "hamza" to "হামজা", "bilal" to "বিলাল", "zayed" to "জায়েদ", "zaid" to "জায়েদ", "sabbir" to "সাব্বির", "tanvir" to "তানভীর", "sakib" to "সাকিব", "rakib" to "রাকিব", "shakil" to "শাকিল",
        "mahmud" to "মাহমুদ", "mamun" to "মামুন", "masud" to "মাসুদ", "faruk" to "ফারুক", "farooq" to "ফারুক", "nasir" to "নাসির", "nasrin" to "নাসরিন", "nasreen" to "নাসরিন", "nayeem" to "নাঈম", "naim" to "নাঈম", "nayem" to "নাঈম",
        "humayun" to "হুমায়ুন", "kabir" to "কবির", "uddin" to "উদ্দিন", "ullah" to "উল্লাহ", "ur" to "উর", "ul" to "উল", "al" to "আল", "miah" to "মিয়া", "mia" to "মিয়া",
        "moni" to "মনি", "noor" to "নূর", "nur" to "নূর", "afrin" to "আফরিন", "mim" to "মিম", "zainab" to "জয়নব", "joynab" to "জয়নব", "sumaiya" to "সুমাইয়া",
        "abu" to "আবু", "quazi" to "কাজী", "qazi" to "কাজী", "kazi" to "কাজী", "umme" to "উম্মে", "um" to "উম্মে", "siddique" to "সিদ্দিক", "siddiqui" to "সিদ্দিকী", "sarker" to "সরকার", "sarkar" to "সরকার", "mia" to "মিয়া", "alam" to "আলম", "haque" to "হক", "hoque" to "হক", "huq" to "হক"
    )
    /** Short forms written in Bangla letters. */
    private val SHORT = mapOf("মোঃ" to "মোহাম্মদ", "মো" to "মোহাম্মদ", "মোছাঃ" to "মোসাম্মত", "মোসাঃ" to "মোসাম্মত", "মুহা" to "মুহাম্মদ", "মোহা" to "মোহাম্মদ", "মু" to "মুহাম্মদ")

    private val CONS = listOf(
        "chh" to "ছ", "sh" to "শ", "ch" to "চ", "kh" to "খ", "gh" to "ঘ", "th" to "থ", "dh" to "ধ", "ph" to "ফ", "bh" to "ভ", "jh" to "ঝ", "zh" to "ঝ", "ng" to "ং", "ck" to "ক",
        "b" to "ব", "c" to "ক", "d" to "দ", "f" to "ফ", "g" to "গ", "h" to "হ", "j" to "জ", "k" to "ক", "l" to "ল", "m" to "ম", "n" to "ন", "p" to "প", "q" to "ক", "r" to "র", "s" to "স", "t" to "ত", "v" to "ভ", "x" to "ক্স", "z" to "জ"
    )
    /** Letter pair: alone (start of a word or after a vowel), and as a sign on a consonant. */
    private val VOW = listOf(
        "aa" to ("আ" to "া"), "ai" to ("আই" to "াই"), "ay" to ("আয়" to "ায়"), "ae" to ("আয়ে" to "ায়ে"), "au" to ("আউ" to "াউ"), "ee" to ("ই" to "ি"), "ei" to ("এই" to "েই"), "ea" to ("ইয়া" to "িয়া"),
        "ia" to ("ইয়া" to "িয়া"), "oo" to ("উ" to "ু"), "ou" to ("ঔ" to "ৌ"), "oy" to ("অয়" to "য়"), "a" to ("আ" to "া"), "e" to ("এ" to "ে"), "i" to ("ই" to "ি"), "o" to ("ও" to "ো"), "u" to ("উ" to "ু")
    )

    private fun word(raw: String): String {
        val w = raw.lowercase()
        KNOWN[w]?.let { return it }
        // "Rahmatullah", "Najimuddin": the known ending said right
        for ((end, bn) in listOf("ullah" to "উল্লাহ", "ulla" to "উল্লাহ", "uddin" to "উদ্দিন")) if (w.endsWith(end) && w.length > end.length + 1) return spell(w.removeSuffix(end)) + bn.replaceFirst("উ", "ু")
        return spell(w)
    }

    private fun spell(w: String): String {
        val out = StringBuilder(); var i = 0; var open = false // open: the last sign is a bare consonant
        while (i < w.length) {
            val rest = w.substring(i)
            val c = CONS.firstOrNull { rest.startsWith(it.first) && !(it.first == "ng" && rest.length > 2 && rest[2] in "aeiou") }
            if (c != null) {
                // the same letter twice, or "h" at the end after a vowel sound
                val twice = c.first.length == 1 && rest.length > 1 && rest[1] == rest[0]
                out.append(c.second); if (twice) out.append("্").append(c.second)
                i += c.first.length + if (twice) 1 else 0
                open = c.second != "ং"
                continue
            }
            val v = VOW.firstOrNull { rest.startsWith(it.first) && !(it.first.last() == 'y' && rest.length > it.first.length && rest[it.first.length] in "aeiou") }
            if (v != null) { out.append(if (open) v.second.second else v.second.first); i += v.first.length; open = false; continue }
            when (rest[0]) {
                'y' -> if (open || out.isEmpty()) { if (out.isEmpty()) { out.append("ইয়"); open = true } else { out.append("ি"); open = false } } else { out.append("য়"); open = true }
                'w' -> { out.append("ও"); open = false }
            }
            i++
        }
        return out.toString().replace("ওআ", "ওয়া").replace("োআ", "োয়া").replace("ুআ", "ুয়া").replace("িআ", "িয়া")
    }

    private fun latin(s: String) = s.any { it in 'a'..'z' || it in 'A'..'Z' }

    /** "Md. Rafiqul Islam" → "মোহাম্মদ রফিকুল ইসলাম". */
    fun name(raw: String): String = raw.replace(Regex("\\(.*?\\)"), " ").split(Regex("[\\s.:,_/\\-]+")).filter { it.isNotBlank() }.joinToString(" ") { w ->
        if (latin(w)) word(w.filter { it.isLetter() }) else SHORT[w] ?: w
    }.trim()

    /** "আব্দুল্লাহ" → "আব্দুল্লাহর". */
    fun whose(name: String): String {
        val last = name.lastOrNull() ?: return name
        return name + when {
            last == 'হ' || last in "\u09BE\u09BF\u09C0\u09C1\u09C2\u09C3\u09C7\u09C8\u09CB" -> "র"
            last == '\u09CC' || last in "অআইঈউঊঋএঐওঔ" -> "য়ের"
            last in "ংঃঁৎ" -> "-এর"
            last in '\u0995'..'\u09B9' || last in "\u09BC\u09DC\u09DD\u09DF" -> "ের"
            else -> "-এর"
        }
    }

    const val GENERAL = "আপনার ক্লাসের সময় হয়েছে, ক্লাসে জয়েন করুন।"

    fun sentence(names: List<String>): String {
        val l = names.map(::name).filter { it.isNotBlank() }
        if (l.isEmpty()) return GENERAL
        val all = if (l.size == 1) l[0] else l.dropLast(1).joinToString(", ") + " ও " + l.last()
        return "আপনার শিক্ষার্থী ${whose(all)} ক্লাসের সময় হয়েছে, ক্লাসে জয়েন করুন।"
    }
}
