package pt.placardlive

import android.app.Activity
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

data class Jogo(
    val grupo: String, val casa: String, val fora: String,
    val minuto: Int, val golosCasa: Int, val golosFora: Int,
    val quotaCasa: Double, val quotaEmpate: Double, val quotaFora: Double
)

class MainActivity : Activity() {
    private val handler = Handler(Looper.getMainLooper())
    private lateinit var titulo: TextView
    private lateinit var relogio: TextView
    private lateinit var lista: LinearLayout
    private lateinit var estado: TextView
    private lateinit var diag: TextView
    private var ultimaLeitura = 0L
    private var jogos: List<Jogo> = emptyList()
    private var piscar = true
    private var aLer = false
    private var geracao = 0
    private var falhasSeguidas = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val raiz = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.WHITE)
            setPadding(dp(10), dp(8), dp(10), dp(8))
        }
        val topo = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        titulo = TextView(this).apply { text = "● 0 jogos"; textSize = 17f; setTypeface(typeface, Typeface.BOLD); setTextColor(Color.rgb(17, 24, 39)) }
        relogio = TextView(this).apply { text = "0:00"; textSize = 12f; setTextColor(Color.rgb(107, 114, 128)); gravity = Gravity.END }
        val atualizar = Button(this).apply {
            text = "Atualizar"; textSize = 12f; setPadding(dp(10), 0, dp(10), 0)
            setOnClickListener { ler(forcar = true) }
        }
        topo.addView(titulo, LinearLayout.LayoutParams(0, -2, 1f))
        topo.addView(relogio)
        topo.addView(atualizar)
        raiz.addView(topo)
        estado = TextView(this).apply {
            text = "A ler jogos ao vivo…"; textSize = 11f
            setTextColor(Color.rgb(107, 114, 128)); setPadding(0, dp(2), 0, dp(2))
        }
        raiz.addView(estado)
        diag = TextView(this).apply {
            text = ""; textSize = 10f; maxLines = 3
            ellipsize = android.text.TextUtils.TruncateAt.END
            setTextColor(Color.rgb(156, 163, 175)); setPadding(0, dp(1), 0, dp(2))
        }
        raiz.addView(diag)
        val scroll = ScrollView(this)
        lista = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        scroll.addView(lista)
        raiz.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(raiz)
        desenhar()
        ler()
        handler.post(object : Runnable {
            override fun run() {
                piscar = !piscar
                val idade = if (ultimaLeitura == 0L) 0 else (System.currentTimeMillis() - ultimaLeitura) / 1000
                relogio.text = "%d:%02d".format(idade / 60, idade % 60)
                desenharLuzes()
                handler.postDelayed(this, 1000)
            }
        })
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun hora(): String =
        java.text.SimpleDateFormat("HH:mm", java.util.Locale("pt", "PT")).format(java.util.Date())

    // Fonte HTTP direta (sem WebView). O Placard/Playtech não tem API
    // pública da lista ao vivo: a página é uma SPA com websocket e a
    // leitura por WebView ficava presa no banner/shell (0 jogos nas
    // versões 1.0-1.6). Live2Sport publica JSON gratuito sem chave com
    // jogos de futebol ao vivo, resultado, minuto e quotas 1X2 de
    // mercado. Não são as quotas do Placard: confirmar sempre lá.
    private fun ler(forcar: Boolean = false) {
        if (aLer && !forcar) return
        aLer = true
        val g = ++geracao
        estado.text = "A ler jogos ao vivo…"
        thread {
            var erro: String? = null
            var lidos: List<Jogo> = emptyList()
            var detalhe = ""
            try {
                val url = URL("https://live2sport.com/api/v1/matches?sport=soccer&status=live&limit=200")
                val lig = url.openConnection() as HttpURLConnection
                lig.connectTimeout = 15000
                lig.readTimeout = 20000
                lig.setRequestProperty("Accept", "application/json")
                lig.setRequestProperty("User-Agent", "PlacardLive/1.7 Android")
                val codigo = lig.responseCode
                val corpo = (if (codigo in 200..299) lig.inputStream else lig.errorStream)
                    ?.bufferedReader(Charsets.UTF_8)?.readText() ?: ""
                if (codigo !in 200..299) throw Exception("HTTP $codigo")
                val raizJson = JSONObject(corpo)
                val arr = raizJson.optJSONArray("matches")
                val total = arr?.length() ?: 0
                var semDados = 0
                val listaLidos = mutableListOf<Jogo>()
                if (arr != null) for (i in 0 until arr.length()) {
                    val m = arr.optJSONObject(i) ?: continue
                    if (m.optString("status") != "live") continue
                    val odds = m.optJSONObject("market_odds")
                    val score = m.optJSONObject("score")
                    val live = score?.optString("live")?.takeIf { it.isNotBlank() && it != "null" }
                    val periodo = score?.optString("live_period")?.takeIf { it.isNotBlank() && it != "null" }
                    val minuto = periodo?.let { Regex("(\\d{1,3})\\s*'").find(it)?.groupValues?.get(1)?.toIntOrNull() }
                    val placar = live?.let { Regex("^(\\d+)\\s*[:\\-]\\s*(\\d+)$").find(it.trim()) }
                    val qc = odds?.optDouble("home", 0.0) ?: 0.0
                    val qe = odds?.optDouble("draw", 0.0) ?: 0.0
                    val qf = odds?.optDouble("away", 0.0) ?: 0.0
                    if (minuto == null || placar == null || qc <= 1.0 || qe <= 1.0 || qf <= 1.0) { semDados++; continue }
                    val liga = m.optString("league").ifBlank { "Futebol" }
                    val pais = m.optString("country").replace('-', ' ')
                    listaLidos.add(Jogo(
                        if (pais.isBlank()) liga else "$liga · $pais",
                        m.optString("home_team"), m.optString("away_team"),
                        minuto, placar.groupValues[1].toInt(), placar.groupValues[2].toInt(),
                        qc, qe, qf))
                }
                lidos = listaLidos.distinctBy { it.casa + "|" + it.fora }
                    .filter { it.casa.isNotBlank() && it.fora.isNotBlank() && it.minuto in 0..130 }
                detalhe = "Live2Sport ${hora()} · $total ao vivo na fonte, ${lidos.size} com minuto/resultado/quotas, $semDados sem dados completos. Quotas de mercado, confirmar no Placard."
            } catch (e: Exception) {
                erro = e.message ?: e.javaClass.simpleName
            }
            runOnUiThread {
                if (g != geracao) return@runOnUiThread
                aLer = false
                if (erro != null) {
                    falhasSeguidas++
                    estado.text = "Sem ligação à fonte de jogos. A tentar outra vez…"
                    diag.text = "Erro: $erro · ${hora()}"
                    desenhar()
                    handler.postDelayed({ if (!aLer) ler() },
                        when (falhasSeguidas) { 1 -> 15000L; 2 -> 30000L; else -> 60000L })
                } else {
                    falhasSeguidas = 0
                    jogos = lidos
                    ultimaLeitura = System.currentTimeMillis()
                    estado.text = if (lidos.isEmpty())
                        "Sem jogos ao vivo com minuto, resultado e quotas agora · leitura das ${hora()}"
                    else "${lidos.size} jogos ao vivo · leitura das ${hora()} · confirmar no Placard"
                    diag.text = detalhe
                    desenhar()
                    handler.postDelayed({ if (!aLer) ler() }, 45000)
                }
            }
        }
    }

    private fun lambdas(j: Jogo): Pair<Double, Double> {
        val p1 = 1 / j.quotaCasa; val px = 1 / j.quotaEmpate; val p2 = 1 / j.quotaFora
        val s = p1 + px + p2
        val forcaCasa = (p1 / s) + 0.5 * (px / s)
        val total = 2.6
        return Pair(total * forcaCasa, total * (1 - forcaCasa))
    }

    private fun probGolo20(lambda: Double, minuto: Int): Double {
        val restantes = max(0, 90 - minuto)
        val janela = min(20, restantes)
        return 1 - exp(-lambda * janela / 90.0)
    }

    private fun poisson(lambda: Double, k: Int): Double {
        var f = 1.0; for (n in 2..k) f *= n
        return exp(-lambda) * lambda.pow(k) / f
    }

    // Resultado mais provável no fim da parte a decorrer + probabilidade dele.
    private fun previsaoParte(j: Jogo): String {
        val (lc, lf) = lambdas(j)
        val fimParte = if (j.minuto < 45) 45 else 90
        val restantes = max(0, fimParte - j.minuto)
        var melhor = ""; var melhorP = -1.0
        for (a in 0..3) for (b in 0..3) {
            val p = poisson(lc * restantes / 90.0, a) * poisson(lf * restantes / 90.0, b)
            if (p > melhorP) {
                melhorP = p
                val gc = j.golosCasa + a; val gf = j.golosFora + b
                val vencedor = when { gc > gf -> j.casa; gf > gc -> j.fora; else -> "empate" }
                melhor = "%s: %s %d-%d · %d%%".format(
                    if (j.minuto < 45) "1.ª parte" else "2.ª parte", vencedor, gc, gf, (p * 100).toInt())
            }
        }
        return melhor
    }

    private val luzes = mutableListOf<TextView>()
    private fun desenharLuzes() { luzes.forEach { it.alpha = if (piscar) 1f else 0.15f } }

    private fun desenhar() {
        titulo.text = if (jogos.size == 1) "● 1 jogo" else "● ${jogos.size} jogos"
        // Ecrã principal limpo: com jogos, só número, relógio, Atualizar e
        // lista. Estado/diagnóstico só aparecem sem jogos, pequenos.
        estado.visibility = if (jogos.isEmpty()) View.VISIBLE else View.GONE
        diag.visibility = if (diag.text.isNotEmpty()) View.VISIBLE else View.GONE
        lista.removeAllViews(); luzes.clear()
        if (jogos.isEmpty()) return
        var grupoAtual = ""
        for (j in jogos) {
            if (j.grupo != grupoAtual) {
                grupoAtual = j.grupo
                lista.addView(TextView(this).apply {
                    text = grupoAtual; textSize = 11f; setTypeface(typeface, Typeface.BOLD)
                    setTextColor(Color.rgb(75, 85, 99)); setPadding(0, dp(8), 0, dp(2))
                })
            }
            val (lc, lf) = lambdas(j)
            val pc = probGolo20(lc, j.minuto); val pf = probGolo20(lf, j.minuto)
            val caixa = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setBackgroundColor(Color.rgb(249, 250, 251)); setPadding(dp(6), dp(4), dp(6), dp(4))
            }
            val linha = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            linha.addView(TextView(this).apply {
                text = "${j.minuto}'\n${j.golosCasa}–${j.golosFora}"; textSize = 11f
                setTextColor(Color.rgb(107, 114, 128)); gravity = Gravity.CENTER
            }, LinearLayout.LayoutParams(dp(36), -2))
            linha.addView(botaoEquipa(j.casa, pc, pc >= pf),
                LinearLayout.LayoutParams(0, dp(36), 1f).apply { rightMargin = dp(3) })
            linha.addView(botaoEquipa(j.fora, pf, pf > pc), LinearLayout.LayoutParams(0, dp(36), 1f))
            caixa.addView(linha)
            caixa.addView(TextView(this).apply {
                text = previsaoParte(j); textSize = 11f
                setTextColor(Color.rgb(75, 85, 99)); setPadding(dp(42), dp(2), 0, 0)
            })
            val envolucro = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, dp(2), 0, dp(2)) }
            envolucro.addView(caixa)
            lista.addView(envolucro)
        }
    }

    private fun botaoEquipa(nome: String, prob: Double, maior: Boolean): LinearLayout {
        val pct = (prob * 100).toInt()
        val fundo = if (maior) Color.rgb(22, 163, 74) else Color.rgb(220, 38, 38)
        val caixa = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(fundo); setPadding(dp(6), 0, dp(6), 0)
        }
        if (pct >= 35) {
            val luz = TextView(this).apply { text = "●"; textSize = 7f; setTextColor(Color.rgb(187, 247, 208)) }
            luzes.add(luz); caixa.addView(luz)
        }
        caixa.addView(TextView(this).apply {
            text = nome; textSize = 12f; setTextColor(Color.WHITE); maxLines = 1
        }, LinearLayout.LayoutParams(0, -2, 1f))
        caixa.addView(TextView(this).apply {
            text = "$pct% 20 min"; textSize = 11f; setTypeface(typeface, Typeface.BOLD); setTextColor(Color.WHITE)
        })
        return caixa
    }
}
