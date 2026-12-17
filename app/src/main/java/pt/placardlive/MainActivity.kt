package pt.placardlive

import android.app.Activity
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.webkit.JavascriptInterface
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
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
    private lateinit var web: WebView
    private var ultimaLeitura = 0L
    private var jogos: List<Jogo> = emptyList()
    private var piscar = true

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val raiz = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.rgb(238, 243, 236))
            setPadding(dp(10), dp(8), dp(10), dp(8))
        }
        val topo = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        titulo = TextView(this).apply { text = "● 0 jogos"; textSize = 17f; setTypeface(typeface, Typeface.BOLD); setTextColor(Color.rgb(18, 40, 28)) }
        relogio = TextView(this).apply { text = "0:00"; textSize = 12f; setTextColor(Color.rgb(90, 110, 95)); gravity = Gravity.END }
        val atualizar = Button(this).apply {
            text = "Atualizar"; textSize = 12f; setPadding(dp(10), 0, dp(10), 0)
            setOnClickListener { ler() }
        }
        topo.addView(titulo, LinearLayout.LayoutParams(0, -2, 1f))
        topo.addView(relogio)
        topo.addView(atualizar)
        raiz.addView(topo)
        val scroll = ScrollView(this)
        lista = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        scroll.addView(lista)
        raiz.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        // WebView invisível: lê a página pública do Placard como um navegador.
        // O Placard não tem API pública; se a leitura falhar, a lista fica vazia
        // e o relógio mostra a idade verdadeira dos dados. Nada é inventado.
        web = WebView(this).apply {
            visibility = View.GONE
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            addJavascriptInterface(Ponte(), "PlacardLive")
            webViewClient = object : WebViewClient() {
                override fun onPageFinished(view: WebView, url: String) {
                    handler.postDelayed({ extrair() }, 6000)
                }
            }
        }
        raiz.addView(web, LinearLayout.LayoutParams(1, 1))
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
        handler.postDelayed(object : Runnable {
            override fun run() { ler(); handler.postDelayed(this, 45000) }
        }, 45000)
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun ler() { web.loadUrl("https://www.placard.pt/") }

    private fun extrair() {
        web.evaluateJavascript(
            "(function(){try{var els=[].slice.call(document.querySelectorAll('a,button'));var alvo=els.find(function(e){return /ao vivo|live/i.test(e.innerText||'')});if(alvo&&!/live|vivo/i.test(location.href)){alvo.click();return 'clicou';}return 'ok';}catch(e){return 'erro';}})()"
        ) { handler.postDelayed({
            web.evaluateJavascript("PlacardLive.dados(document.body ? document.body.innerText : '')", null)
        }, 6000) }
    }

    inner class Ponte {
        @JavascriptInterface
        fun dados(texto: String) {
            val lidos = analisar(texto)
            runOnUiThread {
                if (lidos.isNotEmpty()) {
                    jogos = lidos
                    ultimaLeitura = System.currentTimeMillis()
                }
                desenhar()
            }
        }
    }

    // Parser honesto do texto visível da página: só aceita jogos com duas
    // equipas, minuto, resultado e três quotas decimais seguidas (1 X 2).
    private fun analisar(texto: String): List<Jogo> {
        val linhas = texto.lines().map { it.trim() }.filter { it.isNotEmpty() }
        val resultado = mutableListOf<Jogo>()
        val quota = Regex("^\\d+[.,]\\d{2}$")
        val minutoRe = Regex("^(\\d{1,3})['’]$")
        val placarRe = Regex("^(\\d+)\\s*[-–]\\s*(\\d+)$")
        var grupo = "Futebol ao vivo"
        var i = 0
        while (i < linhas.size) {
            val l = linhas[i]
            if (l.length in 4..60 && !quota.matches(l) && l.contains("·")) grupo = l
            // padrão: Casa / Fora / minuto / placar / q1 / qX / q2 (ordem pode variar)
            if (i + 6 < linhas.size && quota.matches(linhas[i + 4]) && quota.matches(linhas[i + 5]) && quota.matches(linhas[i + 6])) {
                val min = minutoRe.find(linhas[i + 2])?.groupValues?.get(1)?.toIntOrNull()
                val pl = placarRe.find(linhas[i + 3])
                if (min != null && pl != null && linhas[i].length > 1 && linhas[i + 1].length > 1) {
                    resultado.add(Jogo(grupo, linhas[i], linhas[i + 1], min,
                        pl.groupValues[1].toInt(), pl.groupValues[2].toInt(),
                        linhas[i + 4].replace(',', '.').toDouble(),
                        linhas[i + 5].replace(',', '.').toDouble(),
                        linhas[i + 6].replace(',', '.').toDouble()))
                    i += 7; continue
                }
            }
            i++
        }
        return resultado.distinctBy { it.casa + it.fora }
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
        titulo.text = "● ${jogos.size} jogos"
        lista.removeAllViews(); luzes.clear()
        if (jogos.isEmpty()) {
            lista.addView(TextView(this).apply {
                text = "A ler os jogos ao vivo do Placard…"
                textSize = 13f; setTextColor(Color.rgb(90, 110, 95)); setPadding(0, dp(16), 0, 0)
            })
            return
        }
        var grupoAtual = ""
        for (j in jogos) {
            if (j.grupo != grupoAtual) {
                grupoAtual = j.grupo
                lista.addView(TextView(this).apply {
                    text = grupoAtual; textSize = 11f; setTypeface(typeface, Typeface.BOLD)
                    setTextColor(Color.rgb(70, 95, 80)); setPadding(0, dp(8), 0, dp(2))
                })
            }
            val (lc, lf) = lambdas(j)
            val pc = probGolo20(lc, j.minuto); val pf = probGolo20(lf, j.minuto)
            val caixa = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setBackgroundColor(Color.WHITE); setPadding(dp(6), dp(4), dp(6), dp(4))
            }
            val linha = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            linha.addView(TextView(this).apply {
                text = "${j.minuto}'\n${j.golosCasa}–${j.golosFora}"; textSize = 11f
                setTextColor(Color.rgb(90, 110, 95)); gravity = Gravity.CENTER
            }, LinearLayout.LayoutParams(dp(36), -2))
            linha.addView(botaoEquipa(j.casa, pc, pc >= pf), LinearLayout.LayoutParams(0, dp(36), 1f))
            linha.addView(botaoEquipa(j.fora, pf, pf > pc), LinearLayout.LayoutParams(0, dp(36), 1f))
            caixa.addView(linha)
            caixa.addView(TextView(this).apply {
                text = previsaoParte(j); textSize = 11f
                setTextColor(Color.rgb(70, 95, 80)); setPadding(dp(42), dp(2), 0, 0)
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
