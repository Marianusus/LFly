package org.sonora.android.data

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import org.sonora.android.api.Track
import org.sonora.android.api.YouTubeArtist
import org.sonora.android.api.YouTubeMusicClient
import org.sonora.android.api.YouTubePlaylist
import org.sonora.android.api.isGenericYouTubeArtist
import java.io.IOException
import java.text.Normalizer
import java.util.Locale
import kotlin.coroutines.coroutineContext

/*
 * "A playlist from a phrase": the words the listener writes ("canzoni tristi per guidare di
 * notte") are understood on this phone, then become ordinary YouTube Music searches.
 */

internal const val PHRASE_MAX_SONGS = 40
/** Below this, less fitting playlists and more songs by one artist are let in. */
private const val PHRASE_ENOUGH_SONGS = 20
/** Fewer than this found for words nobody knows is chance, not an answer. */
private const val PHRASE_MIN_SONGS = 5
private const val PHRASE_PER_ARTIST = 3
private const val PHRASE_MAX_PLAYLISTS = 5
private const val PHRASE_MAX_WORDS = 24
private val PHRASE_SONG_MS = 45_000L..12 * 60_000L

internal enum class PhraseFacet { GENRE, LANGUAGE, DECADE, MOOD, ACTIVITY }

/** Something the phrase asks for; [term] is how it is searched. */
internal data class PhraseConcept(val term: String, val facet: PhraseFacet)

/** What was understood of a phrase. */
internal data class PhrasePlan(
    /** The phrase to search as it was written, without "make me a playlist of" and what is not wanted. */
    val text: String,
    val concepts: Set<PhraseConcept>,
    /** What follows "senza", "without", "fără". */
    val without: Set<PhraseConcept>,
    val withoutWords: Set<String>,
    /** The words that carry a meaning not in the vocabulary. */
    val rest: List<String>,
    /** Groups of words that could be an artist, the longest first. */
    val artistGuesses: List<String>,
    /** "Like Coldplay", not "by Coldplay": known once the artist is. */
    val similar: Boolean,
) {
    val isEmpty: Boolean get() = concepts.isEmpty() && rest.isEmpty() && artistGuesses.isEmpty()

    fun of(facet: PhraseFacet): List<PhraseConcept> = concepts.filter { it.facet == facet }
}

// ---- Vocabulary: "search term: words that mean it", in Italian, English and Romanian without
// accents. A final * stands for any ending.

private const val GENRES = """
pop: pop
rap: rap|rapper*|hip hop|hiphop
trap: trap
drill: drill
rock: rock|rock n roll|rock and roll
metal: metal
punk: punk
grunge: grunge
indie: indie
alternative: alternative|alternativ*
jazz: jazz|swing
blues: blues
soul: soul
r&b: rnb
funk: funk|funky
disco: disco
italo disco: italo disco|italodisco
house: house
techno: techno
trance: trance
edm: edm|electro|elettronic*|electronic*
drum and bass: drum and bass|drum n bass|dnb
dubstep: dubstep
hardstyle: hardstyle
dance: dance
eurodance: eurodance
europop: europop
reggae: reggae
reggaeton: reggaeton|regueton|reggaetton
latin: latin*
salsa: salsa
bachata: bachata
country: country
folk: folk
classical: classical|classica|clasica
opera: opera|lirica
lofi: lofi|lo fi
k-pop: kpop|k pop
j-pop: jpop|j pop
manele: manele*|manea
muzica populara: populara|populare|folclor*
neomelodica: neomelodic*
neapolitan: napoletan*|neapolitan*|napolitan*
cantautori: cantautor*
gospel: gospel
phonk: phonk
afrobeats: afrobeat*|afro
amapiano: amapiano
synthwave: synthwave|retrowave
acoustic: acoustic*|acustic*
piano: piano|pianoforte|pian
instrumental: instrumental*|strumental*|senza parole|senza voce|senza testo|without lyrics|without words|without vocals|no lyrics|no words|no vocals|fara versuri|fara cuvinte|fara voce
soundtrack: soundtrack*|colonna sonora|colonne sonore|coloana sonora|coloane sonore|film|filme|movie*
"""

private const val LANGUAGES = """
italian: italian*|italia|ita
romanian: romanian*|romania|romanesc*|romaneasca|romanesti|romana|rumen*
english: english|ingles*|englez*
spanish: spanish|spagnol*|spaniol*|espanol*
french: french|frances*|francez*|frantuz*
german: german|tedesc*|nemtesc*|germana|germane
portuguese: portuguese|portoghes*|portughez*
brazilian: brazil*|brasil*
korean: korean|corean*
japanese: japanese|giappones*|japonez*
arabic: arab*
turkish: turkish|turca|turco|turche|turcesc*|turcesti
greek: greek|greca|greco|greche|grecesc*|grecesti
russian: russian|russa|russo|russe|russi|rusesc*|rusesti
balkan: balkan*|balcan*
"""

private const val MOODS = """
sad: sad|trist*|piang*|cry|crying|plang*|de plans|malincon*|melanchol*|melancol*|deprim*|depress*
heartbreak: heartbreak*|heartbroken|breakup*|break up|cuore spezzato|cuore infranto|despartir*|inima franta
happy: happy|cheerful|feel good|good mood|felice|felici|felicita|allegr*|gioios*|buonumore|buon umore|fericit*|vesel*|buna dispozitie
love: love|amore|amor|romantic*|innamorat*|dragost*|iubir*|iubit*|indragostit*
chill: chill*|relax*|calm|calma|calme|calmo|calming|peaceful|rilass*|tranquill*|linist*
energetic: energ*|carica|caricarmi|hype|pump*|adrenalin*
motivational: motiva*
angry: angry|rage|arrabbiat*|rabbia|furios*|nervos*
nostalgic: nostalg*
dark: dark|cupa|cupe|oscur*
epic: epic*
oldies: oldies|old|old school|vecchi|vecchie|vecchia|vecchio|veche|vechi*|evergreen|intramontabil*|classici|clasice
new: new|latest|nuov*|novita|recent*|noua|melodii noi|piese noi|noutati
hits: hit|hits|hituri|top|best|migliori|cele mai bune|success*|tormenton*|viral*|trending
summer: summer|beach|estat*|estiv*|spiaggia|mare|vara|plaja|litoral
winter: winter|invern*|iarna
autumn: autumn|autunn*|toamna
spring: spring|primaver*
christmas: christmas|xmas|natale|natalizi*|craciun*|colind*
halloween: halloween
rainy day: rain|rainy|raining|piogg*|piovos*|piove|ploai*|ploioas*|ploios*|ploua
morning: morning|wake up|mattin*|svegli*|dimineat*|trezi*
night: night|nights|midnight|evening|nott*|sera|serata|noapte*|noptii|seara
sunset: sunset|tramont*|apus
"""

private const val ACTIVITIES = """
driving: drive|driving|car|road trip|travel*|guid*|macchina|auto|in viaggio|viaggi*|masina|condus|conduc*|sofat|drum|calator*
workout: workout*|work out|gym|fitness|training|exercise|palestra|allena*|sport*|antrenament*|sala de forta
running: run|running|jogging|corsa|correre|alerg*
study: study*|focus|homework|reading|studi*|concentra*|compiti|leggere|invat*|citit
work: work|working|office|coding|lavor*|ufficio|munc*|birou|lucru|lucrat
sleep: sleep*|dorm*|addorment*|sonno|somn*|adorm*|nanna|culcare
party: party|dancing|club|clubbing|fest*|discotec*|ballar*|balla|balliamo|capodanno|petrec*|chef|dans*|revelion|new year*
cooking: cook|cooking|cucin*|gatit*
cleaning: cleaning|puliz*|pulire|curatenie
shower: shower|doccia
dinner: dinner|cena|aperitiv*|cina
birthday: birthday|compleann*|zi de nastere|ziua de nastere|aniversar*
wedding: wedding|matrimoni*|nunt*
kids: kids|children|bambin*|copii
meditation: medita*|yoga
gaming: gaming|gamer*|videogioch*|videogame*|jocuri
barbecue: barbecue|bbq|grigliat*|gratar
walking: walk|walking|passeggia*|camminar*|plimba*
coffee: coffee|caffe|cafea
"""

private const val DECADE_WORDS = """
1950s: fifties|cinquanta|cincizeci
1960s: sixties|sessanta|saizeci
1970s: seventies|settanta|saptezeci
1980s: eighties|ottanta|optzeci
1990s: nineties|novanta|nouazeci
2000s: noughties|duemila|doua mii
"""

private class Trigger(val words: List<String>, val anyEnding: Boolean, val concept: PhraseConcept)

/** By first letter, the longest first: "italo disco" wins over "disco". */
private val TRIGGERS: Map<Char, List<Trigger>> by lazy {
    listOf(
        PhraseFacet.GENRE to GENRES,
        PhraseFacet.LANGUAGE to LANGUAGES,
        PhraseFacet.DECADE to DECADE_WORDS,
        PhraseFacet.MOOD to MOODS,
        PhraseFacet.ACTIVITY to ACTIVITIES,
    ).flatMap { (facet, table) ->
        table.trim().lines().flatMap { line ->
            val concept = PhraseConcept(line.substringBefore(": "), facet)
            line.substringAfter(": ").split("|").map { Trigger(it.removeSuffix("*").split(" "), it.endsWith("*"), concept) }
        }
    }.sortedByDescending { it.words.size }.groupBy { it.words.first().first() }
}

private fun wordSet(text: String): Set<String> = text.trim().split(Regex("\\s+")).toSet()

/** How a request starts: left out of the search. */
private val REQUEST_WORDS = wordSet(
    """
    fammi fai crea creami dammi metti mettimi vorrei voglio una un uno playlist playlists di con per favore
    give make create me a an i want would d like play please some of
    vreau as vrea fa mi pune da o cu de te rog
    """
)

/** Words that say nothing about the music. */
private val STOP_WORDS = REQUEST_WORDS + wordSet(
    """
    il lo la i gli le l dei degli delle del dello della dell da dal dalla in nel nella nell sul sulla su al alla allo all ai agli alle
    e ed ma che chi cui mentre quando sono sto siamo e' se si mi ti ci io tu mio mia miei mie tuo tua piu molto poco tutto tutta tutti tutte
    ho hai fare faccio voglia meglio troppo troppa troppi troppe cosi quello quella quelli quelle qualcosa qualche canzone canzoni brano brani musica musiche pezzo pezzi roba genere stile tipo come simile simili
    primi prime anni anno insieme amici amica amico ascoltare sentire cantare davvero bella belle belli bello
    about the and or for from by to at on with my your our their his her it is are am im m s t re ve this that when while during
    song songs music track tracks tune tunes something style similar good nice great listen really very too those friend friends years year vibe vibes mood
    si sau dar la pe pentru din ale al lui ei niste cand sunt esti este fie ca precum gen stil stilul in sa prea cel cea cei cele zi intr ce care mai foarte tot toate
    muzica melodie melodii piesa piese cantec cantece ceva despre ascult ascultat anii anul mea meu mele mei prieteni prietenii frumoase buna bune
    """
)

private val NEGATIONS = setOf("senza", "niente", "non", "no", "not", "without", "fara", "nu")
private val AND_WORDS = setOf("e", "ed", "o", "and", "or", "si", "sau")
private val LIKE_WORDS = setOf("come", "tipo", "simile", "simili", "like", "similar", "ca", "gen", "precum", "stile", "stil", "stilul")
private val BY_WORDS = setOf("di", "dei", "degli", "delle", "del", "della", "by", "from", "of", "de", "lui", "cu", "con", "with", "to", "a", "ai", "al")
/** What follows is an occasion or a person ("per la mia ragazza"), not an artist. */
private val PURPOSE_WORDS = setOf("per", "for", "pentru")
/** Where the name of an artist ends. */
private val BREAK_WORDS = setOf("per", "for", "pentru", "quando", "when", "cand", "mentre", "while", "ma", "but", "dar", "da", "in", "con", "with", "cu", "anni", "anii")

/** Not songs, unless the phrase asks for them. */
private val NOT_SONGS = listOf(
    "karaoke", "podcast", "audiobook", "audiolibro", "interview", "intervista", "interviu", "tutorial", "reaction",
    "asmr", "ringtone", "suoneria", "trailer", "compilation", "playlist", "megamix", "white noise", "sound effect", "full album",
    "album completo", "album complet", "tribute to", "originally performed by", "in the style of", "1 hour",
)

/** The words of [text], as written and without accents and capitals, in any script. */
private fun phraseWords(text: String): List<Pair<String, String>> =
    text.replace(Regex("(?i)\\br\\s*(&|['’]?n['’]?|and)\\s*b\\b"), "rnb")
        .replace(Regex("(?i)\\b(don|doesn|isn)['’]t\\b"), "not")
        .replace("&", " e ").replace(",", " e ")
        .split(Regex("[^\\p{L}\\p{M}\\p{N}]+"))
        .map { it to Normalizer.normalize(it, Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "").lowercase(Locale.ROOT) }
        // Also a lone mark, as emoji leave behind.
        .filter { it.second.isNotEmpty() }

private fun plainWords(text: String): List<String> = phraseWords(text).map { it.second }

/** A name for comparisons: "The Weeknd" and "weeknd" are the same. */
private fun nameKey(name: String): String {
    val words = plainWords(name)
    return words.filter { it !in STOP_WORDS }.ifEmpty { words }.joinToString(" ")
}

/** "anni 80", "80's", "1980s", "anii 2000", "2016" at [i]: how many words it takes, and the period. */
private fun decadeAt(words: List<String>, i: Int): Pair<Int, String>? {
    fun decade(digits: String): String? = when {
        Regex("(19[3-9]|20[0-2])0").matches(digits) -> "${digits}s"
        Regex("[3-9]0").matches(digits) -> "19${digits}s"
        Regex("[0-2]0").matches(digits) -> "20${digits}s"
        else -> null
    }
    val word = words[i]
    val next = words.getOrNull(i + 1)
    if (word == "anni" || word == "anii") return next?.let { decade(it.removeSuffix("s")) }?.let { 2 to it }
    if (word.endsWith("s")) return decade(word.removeSuffix("s"))?.let { 1 to it }
    if (next == "s") return decade(word)?.let { 2 to it }
    // "anni 80 e 90"
    if (i >= 3 && words[i - 1] in AND_WORDS && words[i - 3] in setOf("anni", "anii") && word.length == 2) return decade(word)?.let { 1 to it }
    if (word == "2000" || Regex("19[3-9]0").matches(word)) return 1 to "${word}s"
    return if (Regex("19[3-9]\\d|20[0-2]\\d").matches(word)) 1 to word else null
}

private fun yearsOf(period: String): IntRange {
    val year = period.removeSuffix("s").toInt()
    return if (period.endsWith("s")) year..year + 9 else year..year
}

private fun conceptAt(words: List<String>, i: Int): Pair<Int, PhraseConcept>? {
    decadeAt(words, i)?.let { (size, period) -> return size to PhraseConcept(period, PhraseFacet.DECADE) }
    val hit = TRIGGERS[words[i].first()]?.firstOrNull { t ->
        i + t.words.size <= words.size && t.words.indices.all { k ->
            val word = words[i + k]
            if (t.anyEnding && k == t.words.lastIndex) word.startsWith(t.words[k]) else word == t.words[k]
        }
    } ?: return null
    return hit.words.size to hit.concept
}

private enum class Role { CONCEPT, WORD, STOP, OUT }

/**
 * Reads [phrase]. [artists] are the guesses of an earlier reading that turned out to be real
 * artists: their words no longer count as anything else ("Daft Punk" does not ask for punk).
 */
internal fun phrasePlan(phrase: String, artists: List<String> = emptyList()): PhrasePlan {
    val pairs = phraseWords(phrase).take(PHRASE_MAX_WORDS)
    val words = pairs.map { it.second }
    val known = artists.map { it.split(" ") }.sortedByDescending { it.size }
    val roles = arrayOfNulls<Role>(words.size)
    val concepts = LinkedHashSet<PhraseConcept>()
    val without = LinkedHashSet<PhraseConcept>()
    val withoutWords = LinkedHashSet<String>()
    var similar = false

    fun likeBefore(i: Int): Boolean {
        var k = i - 1
        while (k >= 0 && words[k] in STOP_WORDS && words[k] !in LIKE_WORDS) k--
        // "I'd like some Queen" asks for Queen, not for something similar.
        return k >= 0 && words[k] in LIKE_WORDS && !(words[k] == "like" && words.getOrNull(k - 1) in setOf("would", "d", "i"))
    }

    var i = 0
    var negated = false
    var last: Role? = null
    var ruledOut: PhraseFacet? = null
    while (i < words.size) {
        val name = known.firstOrNull { it == words.subList(i, minOf(words.size, i + it.size)) }
        val concept = conceptAt(words, i)
        val size = name?.size ?: concept?.first ?: 1
        val plain = name == null && concept == null
        val kind = when {
            plain && words[i] in NEGATIONS -> Role.OUT
            concept != null && name == null -> Role.CONCEPT
            plain && words[i] in STOP_WORDS -> Role.STOP
            else -> Role.WORD
        }
        // "senza rap e trap": the "without" covers one thing, and goes on after an "and" with
        // things of the same sort ("senza trap, anni 90" does want the nineties).
        val said = last == Role.CONCEPT || last == Role.WORD
        if (kind == Role.OUT) { negated = true; ruledOut = null }
        else if (kind == Role.CONCEPT && ruledOut != null && ruledOut != concept?.second?.facet) negated = false
        else if (negated && said && words[i] !in AND_WORDS && !(last == Role.WORD && kind == Role.WORD)) negated = false
        last = kind
        if (negated) {
            if (kind == Role.CONCEPT) concept?.let { without += it.second; ruledOut = it.second.facet }
            if (kind == Role.WORD) withoutWords += words.subList(i, i + size).filter { it !in STOP_WORDS }
            // An unknown word counts as a genre or a name: "senza Vasco Rossi, anni 90" wants the nineties.
            if (kind == Role.WORD) ruledOut = PhraseFacet.GENRE
        } else {
            if (kind == Role.CONCEPT) concept?.let { concepts += it.second }
            if (name != null && likeBefore(i)) similar = true
        }
        val role = if (negated) Role.OUT else if (name != null) Role.STOP else kind
        repeat(size) { roles[i + it] = role }
        i += size
    }

    val wanted = concepts - without
    val text = pairs.indices.filter { roles[it] != Role.OUT }
        .dropWhile { words[it] in REQUEST_WORDS }
        .joinToString(" ") { pairs[it].first }
    return PhrasePlan(
        text = text,
        concepts = wanted,
        without = without,
        withoutWords = withoutWords,
        rest = words.indices.filter { roles[it] == Role.WORD }.map { words[it] }.distinct(),
        artistGuesses = artistGuesses(words, roles),
        similar = similar,
    )
}

/** The words after "di", "like", "cu"... and the unknown words with what touches them. */
private fun artistGuesses(words: List<String>, roles: Array<Role?>): List<String> {
    val ranges = LinkedHashSet<IntRange>()
    fun add(from: Int, to: Int) {
        var a = from
        var b = to
        while (a <= b && roles[a] == Role.STOP) a++
        while (b >= a && roles[b] == Role.STOP) b--
        if (b - a in 0..4 && (a..b).any { roles[it] == Role.WORD }) ranges += a..b
    }
    fun addWithParts(from: Int, to: Int) {
        add(from, to)
        var start = from
        for (k in from..to + 1) if (k == to + 1 || words[k] in AND_WORDS) {
            add(start, k - 1)
            start = k + 1
        }
    }
    /** "songs for my girlfriend": the word at [i] is who or what the music is for. */
    fun isPurpose(i: Int): Boolean {
        var k = i - 1
        while (k >= 0 && roles[k] == Role.STOP && words[k] !in PURPOSE_WORDS && words[k] !in LIKE_WORDS) k--
        return k >= 0 && roles[k] == Role.STOP && words[k] in PURPOSE_WORDS
    }
    // The whole phrase can be a name with known words in it: "Rage Against the Machine".
    if (roles.none { it == Role.OUT } && words.none { it in BREAK_WORDS }) add(0, words.lastIndex)
    for (i in words.indices) {
        if (roles[i] == Role.STOP && (words[i] in LIKE_WORDS || words[i] in BY_WORDS)) {
            var end = i + 1
            while (end < words.size && roles[end] != Role.OUT && words[end] !in BREAK_WORDS) end++
            addWithParts(i + 1, end - 1)
        }
        if (roles[i] == Role.WORD && (i == 0 || roles[i - 1] != Role.WORD) && !isPurpose(i)) {
            var end = i
            while (end + 1 < words.size && roles[end + 1] == Role.WORD) end++
            add(i, end)
            // "vasco rossi e ligabue", "fabrizio de andre": over the small words, up to the next pause.
            var far = end
            while (far + 1 < words.size && (roles[far + 1] == Role.WORD || (roles[far + 1] == Role.STOP && words[far + 1] !in BREAK_WORDS))) far++
            addWithParts(i, far)
            var a = i
            while (a > 0 && roles[a - 1] == Role.CONCEPT) a--
            var b = end
            while (b + 1 < words.size && roles[b + 1] == Role.CONCEPT) b++
            add(a, b)
            add(i, b)
        }
    }
    return ranges.sortedByDescending { it.last - it.first }.map { words.subList(it.first, it.last + 1).joinToString(" ") }.distinct().take(5)
}

/** "sad italian rap workout 2000s". */
private fun searchTerms(concepts: Collection<PhraseConcept>): String {
    fun terms(facet: PhraseFacet) = concepts.filter { it.facet == facet }.map { it.term }
    val genres = terms(PhraseFacet.GENRE)
    return (terms(PhraseFacet.MOOD) + terms(PhraseFacet.LANGUAGE) + genres + terms(PhraseFacet.ACTIVITY) +
        (if (genres.isEmpty()) listOf("songs") else emptyList()) + terms(PhraseFacet.DECADE)).joinToString(" ")
}

/** What to search for playlists: the phrase itself, what was understood of it, and that without the occasion. */
internal fun PhrasePlan.searches(): List<String> = buildList {
    if (text.isNotBlank()) add(text)
    if (concepts.isNotEmpty()) {
        add(searchTerms(concepts))
        val core = concepts.filter { it.facet != PhraseFacet.ACTIVITY }
        if (core.isNotEmpty() && core.size < concepts.size) add(searchTerms(core))
    }
}.distinctBy { it.lowercase() }

/** At least half of the words nobody knows, found in [words]. */
private fun PhrasePlan.restIn(words: Collection<String>): Boolean =
    rest.isNotEmpty() && rest.count { it in words } * 2 >= rest.size

/** The found playlists worth opening, the best first; true when it says all that matters. */
internal fun choosePhrasePlaylists(plan: PhrasePlan, found: List<YouTubePlaylist>): List<Pair<YouTubePlaylist, Boolean>> {
    class Candidate(val playlist: YouTubePlaylist, val missing: Int, val score: Int)
    val firm = plan.concepts.filter { it.facet != PhraseFacet.MOOD && it.facet != PhraseFacet.ACTIVITY }
    val years = plan.of(PhraseFacet.DECADE).map { yearsOf(it.term) }
    val languages = plan.of(PhraseFacet.LANGUAGE)

    val candidates = found.filter { it.detailId != null }.distinctBy { it.detailId }.mapNotNull { playlist ->
        val title = phrasePlan(playlist.title)
        val words = plainWords(playlist.title)
        val titleYears = title.of(PhraseFacet.DECADE).map { yearsOf(it.term) }
        val sameYears = titleYears.any { t -> years.any { t.first <= it.last && it.first <= t.last } }
        val titleLanguages = title.of(PhraseFacet.LANGUAGE)
        when {
            (playlist.trackCount ?: Int.MAX_VALUE) < PHRASE_MIN_SONGS -> null
            title.concepts.any { it in plan.without } || words.any { it in plan.withoutWords } -> null
            hasOtherThanSongs(words.filter { it != "playlist" && it != "compilation" }, plan) -> null
            // Another decade or another language than the one asked for.
            years.isNotEmpty() && titleYears.isNotEmpty() && !sameYears -> null
            languages.isNotEmpty() && titleLanguages.isNotEmpty() && titleLanguages.none { it in languages } -> null
            else -> {
                fun says(concept: PhraseConcept) =
                    if (concept.facet == PhraseFacet.DECADE) sameYears else concept in title.concepts
                val score = firm.count(::says) * 3 + (plan.concepts - firm.toSet()).count(::says) * 2 +
                    (if (plan.restIn(words)) 2 else 0)
                if (score == 0) null else Candidate(playlist, firm.count { !says(it) }, score)
            }
        }
    }.sortedWith(compareBy<Candidate> { it.missing }.thenByDescending { it.score }).take(PHRASE_MAX_PLAYLISTS)

    val best = candidates.firstOrNull() ?: return emptyList()
    return candidates.map { it.playlist to (it.missing == best.missing && it.score * 2 > best.score) }
}

private fun hasOtherThanSongs(words: List<String>, plan: PhrasePlan): Boolean {
    val title = " ${words.joinToString(" ")} "
    val asked = plainWords(plan.text)
    return NOT_SONGS.any { " $it " in title && !asked.containsAll(it.split(" ")) }
}

/** A song that can stay in the playlist: no karaoke, podcasts, hour-long mixes, or what was ruled out. */
internal fun isPhraseSong(track: Track, plan: PhrasePlan): Boolean {
    if (track.durationMs !in PHRASE_SONG_MS || isGenericYouTubeArtist(track.artist)) return false
    val words = plainWords(track.title)
    if (hasOtherThanSongs(words, plan)) return false
    val year = track.releaseYear
    val periods = plan.of(PhraseFacet.DECADE)
    if (year != null && periods.isNotEmpty() && periods.none { year in yearsOf(it.term) }) return false
    if (plan.withoutWords.isNotEmpty() && (words + plainWords(track.artist)).any { it in plan.withoutWords }) return false
    return plan.without.isEmpty() || phrasePlan(track.title).concepts.none { it in plan.without }
}

/** Songs found by searching the phrase: most only have its words as a title, few are an answer. */
internal fun phraseSongResults(plan: PhrasePlan, found: List<Track>): List<Track> = found.filter { track ->
    if (plan.rest.isNotEmpty()) plan.restIn(plainWords(track.title) + plainWords(track.artist))
    else phrasePlan(track.title).rest.isNotEmpty()
}

/** Songs from one place; [close] when the place fits the phrase as well as the best one. */
internal class PhraseLane(val tracks: List<Track>, val close: Boolean)

/**
 * The playlist from what was found: first the songs in more than one [lanes], then one from each
 * in turn. No song twice, [excluded] ones never, at most [PHRASE_PER_ARTIST] by the same artist
 * unless there would be too few. With [onlyBy], only songs of those artists.
 */
internal fun combinePhraseSongs(
    plan: PhrasePlan,
    lanes: List<PhraseLane>,
    onlyBy: Set<String> = emptySet(),
    excluded: (Track) -> Boolean = { false },
): List<Track> {
    fun ordered(close: Boolean): List<Track> {
        val songs = lanes.filter { it.close == close }.map { lane ->
            lane.tracks.filter { t ->
                isPhraseSong(t, plan) && !excluded(t) && (onlyBy.isEmpty() || t.artistNames().any { nameKey(it) in onlyBy })
            }.distinctBy { songIdentity(it) }
        }
        val times = songs.flatten().groupingBy { songIdentity(it) }.eachCount()
        val (shared, single) = interleave(songs).distinctBy { songIdentity(it) }.partition { times.getValue(songIdentity(it)) > 1 }
        return shared + single
    }

    val out = LinkedHashMap<String, Track>()
    val perArtist = HashMap<String, Int>()
    fun fill(songs: List<Track>, upTo: Int, cap: Int) {
        for (track in songs) {
            if (out.size >= upTo) return
            val lead = artistIdentity(track.artistNames().first())
            if (songIdentity(track) in out || (perArtist[lead] ?: 0) >= cap) continue
            perArtist[lead] = (perArtist[lead] ?: 0) + 1
            out[songIdentity(track)] = track.copy(streamUrl = null)
        }
    }
    val close = ordered(true)
    val others = ordered(false)
    fill(close, PHRASE_MAX_SONGS, if (onlyBy.isEmpty()) PHRASE_PER_ARTIST else Int.MAX_VALUE)
    fill(others, PHRASE_ENOUGH_SONGS, PHRASE_PER_ARTIST)
    fill(close + others, PHRASE_ENOUGH_SONGS, Int.MAX_VALUE)
    return out.values.toList()
}

/** The guesses that are the name of an artist found, each with the artist; no word used twice. */
internal fun matchPhraseArtists(found: List<Pair<String, List<YouTubeArtist>>>): List<Pair<String, YouTubeArtist>> {
    val out = ArrayList<Pair<String, YouTubeArtist>>()
    for ((guess, artists) in found) {
        if (out.any { (taken, _) -> " $guess " in " $taken " }) continue
        // Only among the first: further down there is a namesake for any word.
        val artist = artists.take(3).firstOrNull { it.browseId != null && nameKey(it.name) == nameKey(guess) } ?: continue
        out += guess to artist
    }
    return out
}

/** Where the songs come from. A call that fails throws. */
internal interface PhraseSource {
    suspend fun playlists(query: String): List<YouTubePlaylist>
    suspend fun playlistSongs(id: String): List<Track>
    suspend fun songs(query: String): List<Track>
    suspend fun artists(name: String): List<YouTubeArtist>
    suspend fun artistSongs(browseId: String): List<Track>
    suspend fun radio(track: Track): List<Track>
}

/** The artist's page gives its songs no length, and without one they are left out: the full list goes first. */
internal fun artistPageSongs(top: List<Track>, all: List<Track>): List<Track> = (all + top).distinctBy { it.id }

internal class YouTubePhraseSource(private val client: YouTubeMusicClient) : PhraseSource {
    override suspend fun playlists(query: String) = client.searchPlaylists(query, limit = 20).getOrThrow()
    // The first page, about a hundred songs, is plenty for the few taken from each playlist.
    override suspend fun playlistSongs(id: String) = client.getYouTubePlaylistDetail(id).getOrThrow().tracks
    override suspend fun songs(query: String) = client.searchTracks(query, limit = 25).getOrThrow()
    override suspend fun artists(name: String) = client.searchArtists(name, limit = 5).getOrThrow()
    override suspend fun artistSongs(browseId: String): List<Track> {
        val artist = client.getYouTubeArtistDetail(browseId).getOrThrow()
        // The page has only a handful; its "show all" has the rest.
        val all = artist.songsBrowseId?.takeIf { it.isNotBlank() }
            ?.let { client.getYouTubeArtistSongs(it, artist.songsBrowseParams).getOrNull()?.tracks }.orEmpty()
        return artistPageSongs(artist.topTracks, all)
    }
    override suspend fun radio(track: Track) = client.getYouTubeRadio(track.id).getOrThrow()
}

/**
 * The songs for [phrase]; empty when it means nothing or nothing fits. Throws [IOException] when
 * the catalogue does not answer. Only words of the phrase are ever sent.
 */
internal suspend fun makePhrasePlaylist(
    phrase: String,
    source: PhraseSource,
    excluded: (Track) -> Boolean = { false },
): List<Track> = coroutineScope {
    val plan = phrasePlan(phrase)
    if (plan.isEmpty) return@coroutineScope emptyList()

    val guesses = plan.artistGuesses.map { guess -> async { guess to attempt { source.artists(guess) }.orEmpty() } }.awaitAll()
    val artists = matchPhraseArtists(guesses)
    if (artists.isNotEmpty()) {
        val named = phrasePlan(phrase, artists.map { it.first })
        val songs = artistSongs(named, artists.map { it.second }, source, excluded)
        if (songs.isNotEmpty()) return@coroutineScope songs
    }

    val searched = plan.searches().map { query -> async { attempt { source.playlists(query) } } }.awaitAll()
    if (searched.all { it == null }) throw IOException("No answer to the playlist searches")
    val chosen = choosePhrasePlaylists(plan, interleave(searched.filterNotNull()))
    val words = async { attempt { source.songs(plan.text) }.orEmpty() }
    val opened = chosen.map { (playlist, close) ->
        async { attempt { source.playlistSongs(playlist.detailId.orEmpty()) }?.let { PhraseLane(it, close) } }
    }.awaitAll()
    val lanes = opened.filterNotNull() + PhraseLane(phraseSongResults(plan, words.await()), close = plan.concepts.isEmpty())
    val songs = combinePhraseSongs(plan, lanes, excluded = excluded).takeIf { it.size >= PHRASE_MIN_SONGS }.orEmpty()
    // There were playlists for the phrase, but none could be read: not the same as finding nothing.
    if (songs.isEmpty() && opened.isNotEmpty() && opened.all { it == null }) throw IOException("No answer to the playlists")
    songs
}

private suspend fun artistSongs(
    plan: PhrasePlan,
    artists: List<YouTubeArtist>,
    source: PhraseSource,
    excluded: (Track) -> Boolean,
): List<Track> = coroutineScope {
    val names = artists.map { nameKey(it.name) }.toSet()
    val top = artists.map { artist -> async { attempt { source.artistSongs(artist.browseId.orEmpty()) }.orEmpty() } }.awaitAll()
    if (plan.similar) {
        val radios = interleave(top).take(3).map { seed -> async { attempt { source.radio(seed) }.orEmpty() } }.awaitAll()
        return@coroutineScope combinePhraseSongs(plan, (radios + top).map { PhraseLane(it, close = true) }, excluded = excluded)
    }
    val searched = artists.flatMap { artist ->
        listOfNotNull(artist.name, plan.concepts.takeIf { it.isNotEmpty() }?.let { "${artist.name} ${searchTerms(it)}" })
    }.map { query -> async { attempt { source.songs(query) }.orEmpty() } }.awaitAll()
    combinePhraseSongs(plan, (top + searched).map { PhraseLane(it, close = true) }, onlyBy = names, excluded = excluded)
}

/** Null when the call fails; a cancelled search stops here. */
private suspend fun <T> attempt(block: suspend () -> T): T? {
    val result = runCatching { block() }
    coroutineContext.ensureActive()
    return result.getOrNull()
}
