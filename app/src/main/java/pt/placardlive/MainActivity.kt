package pt.placardlive

import android.app.Activity
import android.app.AlertDialog
import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sqrt

// Placard Live 2.0 — nativo, leve, sem WebView.
// Fonte: Live2Sport (JSON público, quotas de mercado, NÃO são quotas do
// Placard; o Placard/Playtech não tem API pública da lista ao vivo).
// Base de dados local SQLite: jogos, previsões pré-jogo/ao vivo
// (fixa/adaptada), resultados e força das equipas para aprendizagem.

data class Jogo(
    val id: Long, val grupo: String, val casa: String, val fora: String,
    val estado: String, // prematch | live | finished
    val minuto: Int, val gc: Int, val gf: Int,
    val qc: Double, val qe: Double, val qf: Double,
    val kickoff: Long, val intervalo: String?
)

data class Previsao(val resultado: String, val prob: Double)

class BaseDados(ctx: Context) : SQLiteOpenHelper(ctx, "placardlive.db", null, 1) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE matches(id INTEGER PRIMARY KEY, grupo TEXT, casa TEXT, fora TEXT, estado TEXT, gc INTEGER, gf INTEGER, kickoff INTEGER, contado INTEGER DEFAULT 0, atualizado INTEGER)")
        db.execSQL("CREATE TABLE predictions(match_id INTEGER, tipo TEXT, resultado TEXT, prob REAL, minuto INTEGER, criado INTEGER, UNIQUE(match_id,tipo))")
        db.execSQL("CREATE TABLE team_stats(team TEXT PRIMARY KEY, jogos INTEGER DEFAULT 0, gm INTEGER DEFAULT 0, gs INTEGER DEFAULT 0)")
    }
    override fun onUpgrade(db: SQLiteDatabase, o: Int, n: Int) {}

    fun guardarJogo(j: Jogo) {
        val db = writableDatabase
        val cv = ContentValues().apply {
            put("id", j.id); put("grupo", j.grupo); put("casa", j.casa); put("fora", j.fora)
            put("estado", j.estado); put("gc", j.gc); put("gf", j.gf); put("kickoff", j.kickoff)
            put("atualizado", System.currentTimeMillis())
        }
        val existe = db.rawQuery("SELECT contado FROM matches WHERE id=?", arrayOf(j.id.toString()))
        var contado = 0; var existia = false
        if (existe.moveToFirst()) { existia = true; contado = existe.getInt(0) }
        existe.close()
        if (existia) db.update("matches", cv, "id=?", arrayOf(j.id.toString()))
        else db.insert("matches", null, cv)
        if (j.estado == "finished" && contado == 0 && j.gc >= 0) {
            somarEquipa(db, j.casa, j.gc, j.gf); somarEquipa(db, j.fora, j.gf, j.gc)
            db.execSQL("UPDATE matches SET contado=1 WHERE id=?", arrayOf<Any>(j.id))
        }
    }

    private fun somarEquipa(db: SQLiteDatabase, team: String, gm: Int, gs: Int) {
        db.execSQL(
            "INSERT INTO team_stats(team,jogos,gm,gs) VALUES(?,1,?,?) " +
                "ON CONFLICT(team) DO UPDATE SET jogos=jogos+1, gm=gm+excluded.gm, gs=gs+excluded.gs",
            arrayOf(team, gm, gs)
        )
    }

    fun guardarPrevisao(matchId: Long, tipo: String, p: Previsao, minuto: Int, substituir: Boolean) {
        val cv = ContentValues().apply {
            put("match_id", matchId); put("tipo", tipo); put("resultado", p.resultado)
            put("prob", p.prob); put("minuto", minuto); put("criado", System.currentTimeMillis())
        }
        if (substituir) writableDatabase.insertWithOnConflict("predictions", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
        else writableDatabase.insertWithOnConflict("predictions", null, cv, SQLiteDatabase.CONFLICT_IGNORE)
    }

    fun previsao(matchId: Long, tipo: String): Previsao? {
        val c = readableDatabase.rawQuery(
            "SELECT resultado,prob FROM predictions WHERE match_id=? AND tipo=?",
            arrayOf(matchId.toString(), tipo)
        )
        val r = if (c.moveToFirst()) Previsao(c.getString(0), c.getDouble(1)) else null
        c.close(); return r
    }

    // Factor de aprendizagem: ataque/defesa históricos com encolhimento
    // para a média enquanto há poucos jogos. Limitado a [0.7, 1.4].
    fun factores(team: String): Pair<Double, Double> {
        val c = readableDatabase.rawQuery("SELECT jogos,gm,gs FROM team_stats WHERE team=?", arrayOf(team))
        var jogos = 0; var gm = 0; var gs = 0
        if (c.moveToFirst()) { jogos = c.getInt(0); gm = c.getInt(1); gs = c.getInt(2) }
        c.close()
        val media = 1.3; val peso = 6.0
        val ataque = ((gm + peso * media) / (jogos + peso)) / media
        val defesa = ((gs + peso * media) / (jogos + peso)) / media
        return Pair(ataque.coerceIn(0.7, 1.4), defesa.coerceIn(0.7, 1.4))
    }

    fun estatisticas(): String {
        val db = readableDatabase
        fun conta(sql: String): Int {
            val c = db.rawQuery(sql, null); val v = if (c.moveToFirst()) c.getInt(0) else 0; c.close(); return v
        }
        val jogos = conta("SELECT COUNT(*) FROM matches")
        val terminados = conta("SELECT COUNT(*) FROM matches WHERE estado='finished' AND contado=1")
        val equipas = conta("SELECT COUNT(*) FROM team_stats")
        val avaliadas = conta(
            "SELECT COUNT(*) FROM predictions p JOIN matches m ON m.id=p.match_id " +
                "WHERE m.estado='finished' AND p.tipo IN ('pre','fixa')"
        )
        val certas = conta(
            "SELECT COUNT(*) FROM predictions p JOIN matches m ON m.id=p.match_id " +
                "WHERE m.estado='finished' AND p.tipo IN ('pre','fixa') AND p.resultado=(m.gc||'-'||m.gf)"
        )
        val pct = if (avaliadas > 0) " (${certas * 100 / avaliadas}% de resultados exactos)" else ""
        return "Base local: $jogos jogos registados, $terminados terminados, $equipas equipas com histórico. " +
            "Previsões avaliadas: $avaliadas, certas: $certas$pct. A precisão não está medida como garantia."
    }
}

class MainActivity : Activity() {
    private val handler = Handler(Looper.getMainLooper())
    private val executor = Executors.newSingleThreadExecutor()
    private lateinit var bd: BaseDados
    private lateinit var titulo: TextView
    private lateinit var relogio: TextView
    private lateinit var botaoAtualizar: Button
    private val separadores = mutableListOf<TextView>()
    private val listas = mutableListOf<ListView>()
    private val adaptadores = mutableListOf<Adaptador>()
    private var seccao = 1 // 0 pré-jogo, 1 ao vivo, 2 terminados
    private var ultimaAtualizacao = 0L
    private var aAtualizar = false
    private var geracao = 0
    private var ligacaoAtual: HttpURLConnection? = null
    private var falhas = 0
    private var ciclo = 0
    private var piscar = true
    private val dados = arrayOf<List<Jogo>>(emptyList(), emptyList(), emptyList())
    private val fixas = HashMap<Long, Previsao>()
    private val adaptadas = HashMap<Long, Previsao>()
    private val previsoesPre = HashMap<Long, Previsao>()
    // Cache de factores em memória: a lista nunca consulta a BD na thread principal.
    private val factoresCache = java.util.concurrent.ConcurrentHashMap<String, Pair<Double, Double>>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        bd = BaseDados(this)
        val raiz = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setBackgroundColor(Color.WHITE)
            setPadding(dp(10), dp(8), dp(10), dp(4))
        }
        val topo = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        }
        titulo = TextView(this).apply {
            text = "● 0 jogos"; textSize = 17f; setTypeface(typeface, Typeface.BOLD)
            setTextColor(Color.rgb(17, 24, 39))
        }
        relogio = TextView(this).apply {
            text = "0:00"; textSize = 12f; setTextColor(Color.rgb(107, 114, 128))
            setPadding(0, 0, dp(8), 0)
        }
        botaoAtualizar = Button(this).apply {
            textSize = 12f; setPadding(dp(12), 0, dp(12), 0); minHeight = dp(36)
            setOnClickListener { atualizar(forcar = true) }
        }
        estadoBotao(0)
        topo.addView(titulo, LinearLayout.LayoutParams(0, -2, 1f))
        topo.addView(relogio); topo.addView(botaoAtualizar)
        raiz.addView(topo)

        val barra = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(6), 0, dp(2))
        }
        listOf("Pré-jogo", "Ao vivo", "Terminados").forEachIndexed { i, nome ->
            val tv = TextView(this).apply {
                text = nome; textSize = 13f; gravity = Gravity.CENTER
                setPadding(0, dp(7), 0, dp(7))
                setOnClickListener { irPara(i) }
            }
            separadores.add(tv)
            barra.addView(tv, LinearLayout.LayoutParams(0, -2, 1f))
        }
        raiz.addView(barra)

        val palco = FrameLayout(this)
        for (i in 0..2) {
            val lv = ListView(this).apply {
                divider = null; dividerHeight = 0; setBackgroundColor(Color.WHITE)
                isFastScrollEnabled = false
            }
            val ad = Adaptador(i); lv.adapter = ad
            lv.setOnItemClickListener { _, _, pos, _ ->
                val item = ad.getItem(pos)
                if (item is Jogo) mostrarDetalhe(item)
            }
            instalarSwipe(lv)
            listas.add(lv); adaptadores.add(ad)
            palco.addView(lv, FrameLayout.LayoutParams(-1, -1))
        }
        raiz.addView(palco, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(raiz)
        irPara(1, animar = false)
        atualizar(forcar = true)
        handler.post(object : Runnable {
            override fun run() {
                piscar = !piscar
                val idade = if (ultimaAtualizacao == 0L) 0
                    else (System.currentTimeMillis() - ultimaAtualizacao) / 1000
                relogio.text = "%d:%02d".format(idade / 60, idade % 60)
                if (seccao == 1) adaptadores[1].notifyDataSetChanged()
                handler.postDelayed(this, 1000)
            }
        })
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        try { ligacaoAtual?.disconnect() } catch (_: Exception) {}
        executor.shutdownNow()
        super.onDestroy()
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    // 0 normal (preto), 1 a atualizar (verde), 2 concluído (verde, breve)
    private fun estadoBotao(estado: Int) {
        val fundo = GradientDrawable().apply {
            cornerRadius = dp(8).toFloat()
            setColor(when (estado) {
                1 -> Color.rgb(22, 163, 74)
                2 -> Color.rgb(21, 128, 61)
                else -> Color.rgb(17, 24, 39)
            })
        }
        botaoAtualizar.background = fundo
        botaoAtualizar.setTextColor(Color.WHITE)
        botaoAtualizar.text = when (estado) {
            1 -> "A atualizar…"; 2 -> "Atualizado ✓"; else -> "Atualizar"
        }
        botaoAtualizar.isEnabled = estado != 1
        botaoAtualizar.alpha = if (estado == 1) 0.85f else 1f
    }

    private fun irPara(destino: Int, animar: Boolean = true) {
        val anterior = seccao; seccao = destino
        separadores.forEachIndexed { i, tv ->
            val activo = i == destino
            tv.setTextColor(if (activo) Color.WHITE else Color.rgb(75, 85, 99))
            tv.setTypeface(tv.typeface, if (activo) Typeface.BOLD else Typeface.NORMAL)
            tv.background = GradientDrawable().apply {
                cornerRadius = dp(8).toFloat()
                setColor(if (activo) Color.rgb(22, 163, 74) else Color.rgb(243, 244, 246))
            }
        }
        listas.forEachIndexed { i, lv ->
            if (i == destino) {
                lv.visibility = View.VISIBLE
                if (animar && anterior != destino) {
                    val largura = lv.width.takeIf { it > 0 } ?: resources.displayMetrics.widthPixels
                    lv.translationX = if (destino > anterior) largura.toFloat() else -largura.toFloat()
                    lv.animate().translationX(0f).setDuration(220).start()
                } else lv.translationX = 0f
            } else lv.visibility = View.GONE
        }
        actualizarTitulo()
    }

    private fun actualizarTitulo() {
        val n = dados[seccao].size
        val rotulo = when (seccao) { 0 -> "pré-jogo"; 2 -> "terminados"; else -> "jogos" }
        titulo.text = "● $n $rotulo"
    }

    // Deslize horizontal muda de secção sem bloquear a lista vertical:
    // só intercepta quando o movimento é claramente horizontal.
    private fun instalarSwipe(lv: ListView) {
        var x0 = 0f; var y0 = 0f; var horizontal = false
        lv.setOnTouchListener { v, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { x0 = e.x; y0 = e.y; horizontal = false }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.x - x0; val dy = e.y - y0
                    if (!horizontal && abs(dx) > dp(24) && abs(dx) > abs(dy) * 1.6f) horizontal = true
                    if (horizontal) { v.parent?.requestDisallowInterceptTouchEvent(true); return@setOnTouchListener true }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (horizontal) {
                        val dx = e.x - x0
                        if (dx < -dp(60) && seccao < 2) irPara(seccao + 1)
                        else if (dx > dp(60) && seccao > 0) irPara(seccao - 1)
                        horizontal = false
                        return@setOnTouchListener true
                    }
                }
            }
            false
        }
    }

    private fun atualizar(forcar: Boolean = false) {
        if (aAtualizar && !forcar) return
        if (aAtualizar && forcar) { // força: cancela a leitura em curso
            try { ligacaoAtual?.disconnect() } catch (_: Exception) {}
        }
        aAtualizar = true
        val g = ++geracao
        estadoBotao(1)
        val completo = forcar || ciclo % 5 == 0
        ciclo++
        executor.execute {
            var erro: String? = null
            var pre: List<Jogo>? = null; var live: List<Jogo>? = null; var fin: List<Jogo>? = null
            try {
                val liveLidos = lerFonte("live"); live = liveLidos
                val preLidos = if (completo) lerFonte("prematch") else null; pre = preLidos
                val finLidos = if (completo) lerFonte("finished") else null; fin = finLidos
                // Base de dados e previsões fora da thread principal.
                preLidos?.forEach { j ->
                    bd.guardarJogo(j)
                    val p = previsaoFinal(j, 0, 0, 90)
                    bd.guardarPrevisao(j.id, "pre", p, 0, substituir = false)
                    previsoesPre[j.id] = bd.previsao(j.id, "pre") ?: p
                }
                liveLidos.forEach { j ->
                    bd.guardarJogo(j)
                    val adaptada = previsaoFinal(j, j.gc, j.gf, max(0, 90 - j.minuto))
                    adaptadas[j.id] = adaptada
                    bd.guardarPrevisao(j.id, "adaptada", adaptada, j.minuto, substituir = true)
                    if (!fixas.containsKey(j.id)) {
                        bd.guardarPrevisao(j.id, "fixa", adaptada, j.minuto, substituir = false)
                        fixas[j.id] = bd.previsao(j.id, "fixa") ?: adaptada
                    }
                }
                finLidos?.forEach { bd.guardarJogo(it) }
                // Actualiza a cache de aprendizagem fora da thread principal.
                listOfNotNull(preLidos, liveLidos, finLidos).flatten().forEach { j ->
                    factoresCache[j.casa] = bd.factores(j.casa)
                    factoresCache[j.fora] = bd.factores(j.fora)
                }
            } catch (ex: Exception) {
                erro = ex.message ?: ex.javaClass.simpleName
            }
            handler.post {
                if (g != geracao) return@post
                aAtualizar = false
                if (erro != null) {
                    falhas++
                    estadoBotao(0)
                    val espera = when (falhas) { 1 -> 15000L; 2 -> 30000L; else -> 60000L }
                    handler.postDelayed({ atualizar() }, espera)
                } else {
                    falhas = 0
                    pre?.let { dados[0] = it.sortedBy { j -> j.kickoff } }
                    live?.let { dados[1] = it }
                    fin?.let { dados[2] = it.sortedByDescending { j -> j.kickoff } }
                    adaptadores.forEach { it.reconstruir() }
                    ultimaAtualizacao = System.currentTimeMillis() // relógio volta a zero
                    relogio.text = "0:00"
                    actualizarTitulo()
                    estadoBotao(2)
                    handler.postDelayed({ if (!aAtualizar) estadoBotao(0) }, 1500)
                    handler.postDelayed({ atualizar() }, 30000)
                }
            }
        }
    }

    private fun lerFonte(estado: String): List<Jogo> {
        val url = URL("https://live2sport.com/api/v1/matches?sport=soccer&status=$estado&limit=300")
        val lig = url.openConnection() as HttpURLConnection
        ligacaoAtual = lig
        lig.connectTimeout = 12000; lig.readTimeout = 15000
        lig.setRequestProperty("Accept", "application/json")
        lig.setRequestProperty("User-Agent", "PlacardLive/2.0 Android")
        val codigo = lig.responseCode
        val corpo = (if (codigo in 200..299) lig.inputStream else lig.errorStream)
            ?.bufferedReader(Charsets.UTF_8)?.readText() ?: ""
        lig.disconnect()
        if (codigo !in 200..299) throw Exception("HTTP $codigo")
        val arr = JSONObject(corpo).optJSONArray("matches") ?: return emptyList()
        val fmt = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US)
            .apply { timeZone = TimeZone.getTimeZone("UTC") }
        val saida = mutableListOf<Jogo>()
        for (i in 0 until arr.length()) {
            val m = arr.optJSONObject(i) ?: continue
            val odds = m.optJSONObject("market_odds")
            val qc = odds?.optDouble("home", 0.0) ?: 0.0
            val qe = odds?.optDouble("draw", 0.0) ?: 0.0
            val qf = odds?.optDouble("away", 0.0) ?: 0.0
            val casa = m.optString("home_team"); val fora = m.optString("away_team")
            if (casa.isBlank() || fora.isBlank()) continue
            if (estado != "finished" && (qc <= 1.0 || qe <= 1.0 || qf <= 1.0)) continue
            val score = m.optJSONObject("score")
            val kickoff = try { fmt.parse(m.optString("kickoff_utc"))?.time ?: 0L } catch (_: Exception) { 0L }
            var minuto = 0; var gc = 0; var gf = 0; var intervalo: String? = null
            val breakdown = score?.optString("breakdown")?.takeIf { it.isNotBlank() && it != "null" }
            if (breakdown != null) {
                val mm = Regex("\\((\\d+):(\\d+)").find(breakdown)
                if (mm != null) intervalo = "${mm.groupValues[1]}-${mm.groupValues[2]}"
            }
            when (estado) {
                "live" -> {
                    val live = score?.optString("live")?.takeIf { it.isNotBlank() && it != "null" } ?: continue
                    val placar = Regex("^(\\d+)\\s*[:\\-]\\s*(\\d+)$").find(live.trim()) ?: continue
                    gc = placar.groupValues[1].toInt(); gf = placar.groupValues[2].toInt()
                    val periodo = score?.optString("live_period") ?: ""
                    minuto = when {
                        periodo.contains("Half-time", true) -> { intervalo = "$gc-$gf"; 45 }
                        else -> Regex("(\\d{1,3})\\s*'").find(periodo)?.groupValues?.get(1)?.toIntOrNull()
                            ?: if (kickoff > 0) (((System.currentTimeMillis() - kickoff) / 60000).toInt()).coerceIn(1, 90) else 1
                    }
                }
                "finished" -> {
                    val fin = score?.optString("final")?.takeIf { it.isNotBlank() && it != "null" } ?: continue
                    val placar = Regex("^(\\d+)\\s*[:\\-]\\s*(\\d+)$").find(fin.trim()) ?: continue
                    gc = placar.groupValues[1].toInt(); gf = placar.groupValues[2].toInt(); minuto = 90
                }
            }
            val liga = m.optString("league").ifBlank { "Futebol" }
            val pais = m.optString("country").replace('-', ' ')
            saida.add(Jogo(
                m.optLong("id"), if (pais.isBlank()) liga else "$liga · $pais",
                casa, fora, estado, minuto.coerceIn(0, 130), gc, gf, qc, qe, qf, kickoff, intervalo
            ))
        }
        return saida.distinctBy { it.id }
    }

    // ---- Modelo Poisson a partir das quotas, ajustado pela base local ----
    private fun lambdas(j: Jogo): Pair<Double, Double> {
        val p1 = 1 / j.qc; val px = 1 / j.qe; val p2 = 1 / j.qf
        val s = p1 + px + p2
        val forcaCasa = (p1 / s) + 0.5 * (px / s)
        val total = 2.6
        var lc = total * forcaCasa; var lf = total * (1 - forcaCasa)
        val (atqC, defC) = factoresCache[j.casa] ?: Pair(1.0, 1.0)
        val (atqF, defF) = factoresCache[j.fora] ?: Pair(1.0, 1.0)
        lc *= sqrt(atqC * defF).coerceIn(0.75, 1.35)
        lf *= sqrt(atqF * defC).coerceIn(0.75, 1.35)
        return Pair(lc, lf)
    }

    private fun poisson(lambda: Double, k: Int): Double {
        var f = 1.0; for (n in 2..k) f *= n
        return exp(-lambda) * lambda.pow(k) / f
    }

    private fun previsaoFinal(j: Jogo, gc: Int, gf: Int, minutosRestantes: Int): Previsao {
        val (lc, lf) = lambdas(j)
        var melhor = "$gc-$gf"; var melhorP = -1.0
        for (a in 0..4) for (b in 0..4) {
            val p = poisson(lc * minutosRestantes / 90.0, a) * poisson(lf * minutosRestantes / 90.0, b)
            if (p > melhorP) { melhorP = p; melhor = "${gc + a}-${gf + b}" }
        }
        return Previsao(melhor, melhorP)
    }

    private fun probGolo20(lambda: Double, minuto: Int): Double {
        val janela = min(20, max(0, 90 - minuto))
        return 1 - exp(-lambda * janela / 90.0)
    }

    private fun linhaParte(j: Jogo): String {
        if (j.minuto == 45 && j.intervalo != null) return "Intervalo: ${j.gc}-${j.gf}"
        val (lc, lf) = lambdas(j)
        val fimParte = if (j.minuto < 45) 45 else 90
        val restantes = max(0, fimParte - j.minuto)
        var melhor = ""; var melhorP = -1.0
        for (a in 0..3) for (b in 0..3) {
            val p = poisson(lc * restantes / 90.0, a) * poisson(lf * restantes / 90.0, b)
            if (p > melhorP) {
                melhorP = p
                val gc = j.gc + a; val gf = j.gf + b
                val vencedor = when { gc > gf -> j.casa; gf > gc -> j.fora; else -> "empate" }
                melhor = "%s: %s %d-%d · %d%%".format(
                    if (j.minuto < 45) "1.ª parte" else "2.ª parte", vencedor, gc, gf, (p * 100).toInt())
            }
        }
        return melhor
    }

    private fun mostrarDetalhe(j: Jogo) {
        executor.execute {
            val fixa = bd.previsao(j.id, "fixa"); val pre = bd.previsao(j.id, "pre")
            val adaptada = adaptadas[j.id]
            val stats = bd.estatisticas()
            val (lc, lf) = lambdas(j)
            val texto = buildString {
                append("${j.grupo}\n${j.casa} x ${j.fora}\n")
                when (j.estado) {
                    "live" -> append("Minuto ${j.minuto}' · ${j.gc}-${j.gf}\n")
                    "finished" -> append("Resultado final ${j.gc}-${j.gf}")
                        .also { if (j.intervalo != null) append(" (intervalo ${j.intervalo})") }
                        .also { append("\n") }
                    else -> append("Início: " + SimpleDateFormat("HH:mm", Locale("pt", "PT")).format(Date(j.kickoff)) + "\n")
                }
                if (j.qc > 1) append("Quotas de mercado: ${j.qc} / ${j.qe} / ${j.qf}\n")
                append("Golo em 20 min: ${j.casa} ${(probGolo20(lc, j.minuto) * 100).toInt()}% · " +
                    "${j.fora} ${(probGolo20(lf, j.minuto) * 100).toInt()}%\n")
                if (pre != null) append("Previsão pré-jogo: ${pre.resultado} · ${(pre.prob * 100).toInt()}%\n")
                if (fixa != null) append("Fixa: ${fixa.resultado} · ${(fixa.prob * 100).toInt()}%\n")
                if (adaptada != null && j.estado == "live")
                    append("Adaptada: ${adaptada.resultado} · ${(adaptada.prob * 100).toInt()}%\n")
                append("Cartões: sem informação na fonte de dados.\n\n")
                append("$stats\n\n")
                append("Fonte: Live2Sport, quotas de mercado — não são as quotas do Placard. " +
                    "Confirma sempre no Placard antes de apostar. Nenhuma percentagem é garantia.")
            }
            handler.post {
                AlertDialog.Builder(this)
                    .setTitle("${j.casa} x ${j.fora}")
                    .setMessage(texto)
                    .setPositiveButton("Fechar", null)
                    .show()
            }
        }
    }

    // ---- Lista eficiente com reciclagem de linhas ----
    inner class Adaptador(private val seccaoIdx: Int) : BaseAdapter() {
        private var itens: List<Any> = emptyList() // String = cabeçalho, Jogo = jogo
        fun reconstruir() {
            val lista = mutableListOf<Any>(); var grupo = ""
            for (j in dados[seccaoIdx]) {
                if (j.grupo != grupo) { grupo = j.grupo; lista.add(grupo) }
                lista.add(j)
            }
            itens = lista; notifyDataSetChanged()
        }
        override fun getCount() = itens.size
        override fun getItem(pos: Int): Any = itens[pos]
        override fun getItemId(pos: Int) = pos.toLong()
        override fun getViewTypeCount() = 2
        override fun getItemViewType(pos: Int) = if (itens[pos] is String) 0 else 1
        override fun isEnabled(pos: Int) = itens[pos] is Jogo

        override fun getView(pos: Int, convertView: View?, parent: ViewGroup?): View {
            val item = itens[pos]
            if (item is String) {
                val tv = (convertView as? TextView) ?: TextView(this@MainActivity)
                tv.text = item; tv.textSize = 11f
                tv.setTypeface(tv.typeface, Typeface.BOLD)
                tv.setTextColor(Color.rgb(75, 85, 99))
                tv.setPadding(dp(2), dp(8), 0, dp(2))
                return tv
            }
            val j = item as Jogo
            val caixa = (convertView as? LinearLayout) ?: construirLinha()
            preencherLinha(caixa, j)
            return caixa
        }

        private fun construirLinha(): LinearLayout {
            val caixa = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.VERTICAL
                setBackgroundColor(Color.rgb(249, 250, 251))
                setPadding(dp(6), dp(4), dp(6), dp(4))
                layoutParams = android.widget.AbsListView.LayoutParams(-1, -2)
            }
            val linha = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            }
            linha.addView(TextView(this@MainActivity).apply {
                textSize = 11f; gravity = Gravity.CENTER
                setTextColor(Color.rgb(107, 114, 128)); tag = "minuto"
            }, LinearLayout.LayoutParams(dp(40), -2))
            for (lado in 0..1) {
                val botao = LinearLayout(this@MainActivity).apply {
                    orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(6), 0, dp(6), 0); tag = "equipa$lado"
                }
                botao.addView(TextView(this@MainActivity).apply {
                    text = "●"; textSize = 7f; tag = "luz"
                    setTextColor(Color.rgb(187, 247, 208))
                })
                botao.addView(TextView(this@MainActivity).apply {
                    textSize = 12f; maxLines = 1; tag = "nome"; setTextColor(Color.WHITE)
                }, LinearLayout.LayoutParams(0, -2, 1f))
                botao.addView(TextView(this@MainActivity).apply {
                    textSize = 11f; tag = "pct"; setTextColor(Color.WHITE)
                    setTypeface(typeface, Typeface.BOLD)
                })
                linha.addView(botao, LinearLayout.LayoutParams(0, dp(36), 1f)
                    .apply { if (lado == 0) rightMargin = dp(3) })
            }
            caixa.addView(linha)
            caixa.addView(TextView(this@MainActivity).apply {
                textSize = 11f; tag = "info"; setTextColor(Color.rgb(75, 85, 99))
                setPadding(dp(46), dp(2), 0, 0)
            })
            caixa.addView(TextView(this@MainActivity).apply {
                textSize = 11f; tag = "fixa"; setTextColor(Color.rgb(75, 85, 99))
                setPadding(dp(46), 0, 0, 0)
            })
            return caixa
        }

        private fun preencherLinha(caixa: LinearLayout, j: Jogo) {
            val minuto = caixa.findViewWithTag<TextView>("minuto")
            val info = caixa.findViewWithTag<TextView>("info")
            val fixaTv = caixa.findViewWithTag<TextView>("fixa")
            val (lc, lf) = lambdas(j)
            val pc = probGolo20(lc, j.minuto); val pf = probGolo20(lf, j.minuto)
            when (j.estado) {
                "live" -> {
                    minuto.text = "${j.minuto}'\n${j.gc}–${j.gf}"
                    info.text = linhaParte(j)
                    val f = fixas[j.id]; val a = adaptadas[j.id]
                    fixaTv.text = if (f != null && a != null)
                        "Fixa ${f.resultado} · ${(f.prob * 100).toInt()}%   Adaptada ${a.resultado} · ${(a.prob * 100).toInt()}%"
                    else ""
                    fixaTv.visibility = if (fixaTv.text.isEmpty()) View.GONE else View.VISIBLE
                }
                "prematch" -> {
                    minuto.text = SimpleDateFormat("HH:mm", Locale("pt", "PT")).format(Date(j.kickoff))
                    val p = previsoesPre[j.id]
                    info.text = if (p != null)
                        "Previsão: ${p.resultado} · ${(p.prob * 100).toInt()}% · quotas ${j.qc}/${j.qe}/${j.qf}"
                    else "Quotas ${j.qc}/${j.qe}/${j.qf}"
                    fixaTv.visibility = View.GONE
                }
                else -> {
                    minuto.text = "Fim\n${j.gc}–${j.gf}"
                    val p = previsoesPre[j.id] ?: fixas[j.id]
                    info.text = buildString {
                        append("Resultado ${j.gc}-${j.gf}")
                        if (j.intervalo != null) append(" (intervalo ${j.intervalo})")
                        if (p != null) append(" · previsão ${p.resultado} · ${(p.prob * 100).toInt()}%")
                    }
                    fixaTv.visibility = View.GONE
                }
            }
            preencherEquipa(caixa, 0, j.casa, pc, pc >= pf, j.estado == "live")
            preencherEquipa(caixa, 1, j.fora, pf, pf > pc, j.estado == "live")
        }

        private fun preencherEquipa(caixa: LinearLayout, lado: Int, nome: String,
                                    prob: Double, maior: Boolean, aoVivo: Boolean) {
            val botao = caixa.findViewWithTag<LinearLayout>("equipa$lado")
            botao.setBackgroundColor(
                if (!aoVivo) Color.rgb(55, 65, 81)
                else if (maior) Color.rgb(22, 163, 74) else Color.rgb(220, 38, 38)
            )
            val luz = botao.findViewWithTag<TextView>("luz")
            val pct = (prob * 100).toInt()
            luz.visibility = if (aoVivo && pct >= 35) View.VISIBLE else View.GONE
            luz.alpha = if (piscar) 1f else 0.15f
            botao.findViewWithTag<TextView>("nome").text = nome
            botao.findViewWithTag<TextView>("pct").text = if (aoVivo) "$pct% 20 min" else "$pct%"
        }
    }
}
