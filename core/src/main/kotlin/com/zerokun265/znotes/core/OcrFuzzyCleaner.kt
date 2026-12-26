package com.zerokun265.znotes.core

import kotlin.math.min

/**
 * Configurable offline OCR post-processor with:
 * - OCR-confusion-weighted edit distance (penalizes common handwriting misreads like
 *   `R↔N`, `P↔f`, `C↔L`, `S↔5`, `D↔0`, `I↔l↔1` less than unrelated letter swaps)
 * - Compact built-in Italian + English everyday & STEM/university vocabulary
 * - Protected user shorthands/abbreviations (e.g. `IRROT.`, `CONS.`, `POTENZ.`, `DEF.`, `TH.`)
 *   that are never over-corrected (and optionally expanded when mapped to a replacement)
 * - Aggressiveness level `0..3` controlled by BOTH token confidence and weighted edit distance.
 */
object OcrFuzzyCleaner {

    /**
     * Default protected STEM / lecture abbreviations (mapping a shorthand to itself
     * protects it from fuzzy spellcheck; mapping to another string expands it).
     */
    val DEFAULT_SHORTHANDS: Map<String, String> = linkedMapOf(
        "IRROT." to "IRROT.",
        "CONS." to "CONS.",
        "POTENZ." to "POTENZ.",
        "DIFF." to "DIFF.",
        "CONT." to "CONT.",
        "DIM." to "DIM.",
        "DEF." to "DEF.",
        "TH." to "TH.",
        "OSS." to "OSS.",
        "ES." to "ES.",
        "Q.E.D." to "Q.E.D.",
        "C.V.D." to "C.V.D.",
        "IFF" to "IFF",
        "WLOG" to "WLOG"
    )

    /** Common handwritten OCR character confusions (cost 0.45 instead of 1.0). */
    private val CONFUSION_PAIRS: Set<Long> = buildSet {
        fun addPair(a: Char, b: Char) {
            val la = a.lowercaseChar().code.toLong()
            val lb = b.lowercaseChar().code.toLong()
            add((la shl 16) or lb)
            add((lb shl 16) or la)
        }
        addPair('r', 'n')
        addPair('p', 'f')
        addPair('c', 'l')
        addPair('c', 'e')
        addPair('s', '5')
        addPair('d', '0')
        addPair('o', '0')
        addPair('o', 'a')
        addPair('o', 'e')
        addPair('i', 'l')
        addPair('i', '1')
        addPair('l', '1')
        addPair('u', 'v')
        addPair('u', 'n')
        addPair('m', 'n')
        addPair('t', 'f')
        addPair('t', 'l')
        addPair('g', 'q')
        addPair('g', '9')
        addPair('b', '6')
        addPair('b', 'h')
        addPair('z', '2')
        addPair('a', 'à')
        addPair('e', 'è')
        addPair('e', 'é')
        addPair('i', 'ì')
        addPair('o', 'ò')
        addPair('u', 'ù')
    }

    private fun subCost(a: Char, b: Char): Float {
        if (a == b) return 0f
        val key = (a.code.toLong() shl 16) or b.code.toLong()
        return if (key in CONFUSION_PAIRS) 0.45f else 1.0f
    }

    /** OCR-confusion-weighted Damerau-Levenshtein distance on lowercased strings. */
    fun weightedDistance(a: String, b: String): Float {
        val n = a.length
        val m = b.length
        if (n == 0) return m.toFloat()
        if (m == 0) return n.toFloat()
        val dp = Array(n + 1) { FloatArray(m + 1) }
        for (i in 0..n) dp[i][0] = i.toFloat()
        for (j in 0..m) dp[0][j] = j.toFloat()
        for (i in 1..n) {
            val ca = a[i - 1]
            for (j in 1..m) {
                val cb = b[j - 1]
                var best = min(
                    min(dp[i - 1][j] + 1f, dp[i][j - 1] + 1f),
                    dp[i - 1][j - 1] + subCost(ca, cb)
                )
                if (i > 1 && j > 1 && ca == b[j - 2] && a[i - 2] == cb) {
                    best = min(best, dp[i - 2][j - 2] + 0.6f)
                }
                dp[i][j] = best
            }
        }
        return dp[n][m]
    }

    /**
     * Cleans recognized lines/words using configurable aggressiveness:
     * - `level = 0`: Off (returns text unchanged, only applies explicit shorthand expansions if mapped to a different value)
     * - `level = 1`: Gentle (confidence < 0.86, max weighted distance <= 1.05, min word length 4)
     * - `level = 2`: Balanced (confidence < 0.94, max weighted distance <= 1.55, min word length 3)
     * - `level = 3`: Aggressive (confidence < 0.99, max weighted distance <= 2.10, min word length 3)
     */
    fun cleanLines(
        lines: List<List<OcrWordSpan>>,
        level: Int,
        language: String = "auto",
        customShorthands: Map<String, String> = DEFAULT_SHORTHANDS
    ): String {
        val dict = dictionaryFor(language)
        val shorthandUpper = HashMap<String, String>(customShorthands.size * 2)
        for ((k, v) in customShorthands) {
            val trimmed = k.trim()
            if (trimmed.isNotEmpty()) {
                shorthandUpper[trimmed.uppercase()] = v.trim()
            }
        }

        return lines.joinToString("\n") { line ->
            line.joinToString(" ") { span ->
                cleanToken(span.text, span.confidence, level, dict, shorthandUpper)
            }
        }
    }

    /** Convenience helper when only plain text is available (assumes moderate confidence 0.78). */
    fun cleanText(
        rawText: String,
        level: Int,
        language: String = "auto",
        customShorthands: Map<String, String> = DEFAULT_SHORTHANDS,
        defaultConfidence: Float = 0.78f
    ): String {
        val lines = rawText.lines().map { line ->
            line.split(Regex("""\s+""")).filter { it.isNotEmpty() }.map { OcrWordSpan(it, defaultConfidence) }
        }
        return cleanLines(lines, level, language, customShorthands)
    }

    private fun cleanToken(
        token: String,
        confidence: Float,
        level: Int,
        dict: Set<String>,
        shorthandUpper: Map<String, String>
    ): String {
        if (token.isBlank()) return token
        val upperWhole = token.uppercase()
        shorthandUpper[upperWhole]?.let { mapped ->
            return if (mapped.equals(token, ignoreCase = true)) token else mapped
        }

        // Split leading/trailing punctuation while keeping inner letters
        var start = 0
        var end = token.length
        while (start < end && !token[start].isLetterOrDigit()) start++
        while (end > start && !token[end - 1].isLetterOrDigit()) end--
        if (start >= end) return token

        val prefix = token.substring(0, start)
        val core = token.substring(start, end)
        val suffix = token.substring(end)

        // Check shorthand without trailing punctuation or with trailing dot (runs even at level 0)
        shorthandUpper[core.uppercase()]?.let { mapped ->
            return if (mapped.equals(core, ignoreCase = true)) token else prefix + mapped + suffix
        }
        if (suffix.startsWith(".")) {
            val coreDot = "$core."
            shorthandUpper[coreDot.uppercase()]?.let { mapped ->
                return if (mapped.equals(coreDot, ignoreCase = true)) token else prefix + mapped + suffix.substring(1)
            }
        }

        if (level <= 0) return token

        // Skip numbers, formulas, mixed symbols, or short acronyms (<=2 chars or all-caps <= 5 with dot)
        val digits = core.count { it.isDigit() }
        val letters = core.count { it.isLetter() }
        if (letters == 0 || (digits > 0 && digits >= letters)) return token
        if (core.contains('\\') || core.contains('^') || core.contains('_')) return token
        if (suffix.startsWith(".") && core.all { it.isUpperCase() } && core.length <= 6) return token

        val minLen: Int
        val maxConf: Float
        val maxDist: Float
        when (level.coerceIn(1, 3)) {
            1 -> { minLen = 4; maxConf = 0.86f; maxDist = 1.05f }
            2 -> { minLen = 3; maxConf = 0.94f; maxDist = 1.55f }
            else -> { minLen = 3; maxConf = 0.99f; maxDist = 2.10f }
        }

        if (core.length < minLen) return token
        val lower = core.lowercase()
        if (lower in dict) return token
        if (confidence >= maxConf) return token

        // Scale distance limit down for shorter words so 3–4 letter words aren't distorted
        val effectiveMaxDist = when {
            lower.length <= 3 -> min(maxDist, 0.95f)
            lower.length == 4 -> min(maxDist, 1.15f)
            lower.length == 5 -> min(maxDist, 1.50f)
            else -> maxDist
        }

        var bestWord: String? = null
        var bestDist = effectiveMaxDist + 0.001f
        for (cand in dict) {
            val lenDiff = kotlin.math.abs(cand.length - lower.length)
            if (lenDiff > 2) continue
            val d = weightedDistance(lower, cand)
            if (d < bestDist) {
                bestDist = d
                bestWord = cand
            }
        }

        if (bestWord == null || bestDist > effectiveMaxDist) return token
        return prefix + preserveCasing(core, bestWord) + suffix
    }

    private fun preserveCasing(original: String, replacement: String): String {
        val uppers = original.count { it.isUpperCase() }
        val lowers = original.count { it.isLowerCase() }
        return when {
            uppers >= 2 && uppers > lowers -> replacement.uppercase()
            original.firstOrNull()?.isUpperCase() == true -> replacement.replaceFirstChar { it.uppercaseChar() }
            else -> replacement
        }
    }

    private fun dictionaryFor(language: String): Set<String> = when (language.lowercase()) {
        "en" -> EN_DICT
        "it" -> IT_WORDS
        else -> IT_AND_EN_DICT
    }

    /**
     * Compact built-in Italian everyday + university STEM vocabulary (math, calculus,
     * linear algebra, physics, CS, engineering) for zero-dependency offline cleanup.
     */
    private val IT_WORDS: Set<String> by lazy {
        """
        che per con non una uno due tre quattro cinque sei sette otto nove dieci zero
        del della dello dei degli delle nel nella nello nei negli nelle sul sulla sullo sui sugli sulle
        dal dalla dallo dai dagli dalle al alla allo ai agli alle col coi tra fra come dove quando
        mentre prima dopo sopra sotto dentro fuori vicino lontano sempre spesso mai ancora solo
        anche inoltre oppure quindi allora dunque perciò infatti cioè ovvero ossia invece tuttavia
        però perché poiché siccome affinché sebbene benché mentre quanto quale quali questo questa
        questi queste quello quella quelli quelle stesso stessa stessi stesse ogni tutto tutta tutti
        tutte altro altra altri altre molto molta molti molte poco poca pochi poche troppo troppa
        tale tali certo certa certi certe qualsiasi qualunque ciascuno ciascuna nessuno nessuna
        più già così può sarà farà città università quantità proprietà identità singolarità
        linearità ortogonalità stabilità attività modalità qualità entità verità libertà unità metà età
        essere avere fare dire potere volere dovere sapere vedere andare venire dare stare trovare
        prendere mettere portare lasciare tenere seguire scrivere leggere studiare capire
        calcolare dimostrare verificare osservare considerare assumere supporre definire ottenere
        implica implicano segue seguono esiste esistono vale valgono risulta risultano soddisfa
        soddisfano coincide coincidono converge diverge tende tendono varia variano dipende dipendono
        teorema lemma corollario proposizione definizione osservazione esempio esercizio soluzione
        dimostrazione ipotesi tesi caso casi passo passi metodo metodi algoritmo algoritmi
        funzione funzioni variabile variabili costante costanti parametro parametri valore valori
        dominio codominio immagine controimmagine grafico curva curve superficie superfici
        campo campi vettore vettori vettoriale vettoriali scalare scalari tensore tensori
        gradiente divergenza rotore laplaciano potenziale potenziali conservativo conservativi
        irrotazionale irrotazionali solenoidale circuitazione flusso lavoro energia forza forze
        derivata derivate parziale parziali totale totali differenziale differenziali differenziabile
        integrale integrali doppio triplo curvilineo linea contorno bordo frontiera interno esterno
        limite limiti continuità continuo continua continui continue discontinuità derivabile
        serie successione successioni convergenza convergente divergente monotona limitata
        insieme insiemi sottoinsieme aperto chiuso compatto connesso semplicemente connesso convesso
        spazio spazi piano piani retta rette punto punti segmento distanza norma modulo prodotto
        somma differenza rapporto quoziente potenza radice logaritmo esponenziale seno coseno tangente
        matrice matrici determinante rango traccia autovalore autovalori autovettore autovettori
        sistema sistemi lineare lineari omogeneo equazione equazioni disequazione incognita soluzioni
        polinomio grado radice radici fattore nucleo immagine base dimensione ortogonale normale
        probabilità statistica media varianza deviazione distribuzione evento eventi indipendente
        velocità accelerazione massa momento impulso pressione temperatura volume densità carica
        corrente tensione resistenza capacità circuito onda onde frequenza periodo lunghezza
        tempo spazio stato energia cinetica potenziale meccanica termodinamica elettromagnetismo
        appunti lezione capitolo sezione pagina nota note schema tabella figura formula formule
        importante attenzione ricordare nota bene primo secondo terzo quarto quinto ultimo
        maggiore minore uguale diverso positivo negativo nullo finito infinito reale complesso
        naturale intero razionale irrazionale pari dispari crescente decrescente massimo minimo
        estremo superiore inferiore locale globale assoluto relativo condizione necessaria sufficiente
        """.trim().split(Regex("""\s+""")).toHashSet()
    }

    private val EN_DICT: Set<String> by lazy {
        """
        the and for with that this from have will would could should there their where when
        what which while since because therefore hence thus then also only just even still
        more most some many much such each every both either neither none other another
        same different first second third next last before after above below between under over
        into onto through about around without within during until unless although though
        function functions variable variables constant constants parameter value values domain
        range image graph curve surface field fields vector vectors scalar gradient divergence
        curl laplacian potential conservative irrotational flux work energy force forces
        derivative derivatives partial total differential differentiable integral integrals line
        surface volume boundary interior exterior limit limits continuous continuity sequence
        series convergence convergent divergent bounded monotone compact connected simply convex
        set subset open closed space plane line point points distance norm product sum difference
        matrix matrices determinant rank trace eigenvalue eigenvalues eigenvector linear system
        equation equations solution solutions polynomial degree root kernel basis dimension
        theorem lemma corollary proposition definition remark example exercise proof hypothesis
        claim case method algorithm assume suppose let given show prove verify check note notes
        chapter section page summary formula formulas important remember greater less equal zero
        positive negative finite infinite real complex natural integer rational maximum minimum
        local global condition necessary sufficient implies exists unique continuous smooth
        """.trim().split(Regex("""\s+""")).toHashSet()
    }

    private val IT_AND_EN_DICT: Set<String> by lazy {
        HashSet<String>(IT_WORDS.size + EN_DICT.size).apply {
            addAll(IT_WORDS)
            addAll(EN_DICT)
        }
    }
}
