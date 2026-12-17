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
import android.webkit.CookieManager
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebViewClient
import android.widget.FrameLayout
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
    private lateinit var estado: TextView
    private lateinit var web: WebView
    private var ultimaLeitura = 0L
    private var jogos: List<Jogo> = emptyList()
    private var piscar = true
    private var aLer = false
    private var geracao = 0
    private var falhasSeguidas = 0
    private var ultimoDiag = "sem diagnóstico ainda"
    private lateinit var diag: TextView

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
            text = "A ler os jogos ao vivo do Placard…"; textSize = 11f
            setTextColor(Color.rgb(107, 114, 128)); setPadding(0, dp(2), 0, dp(2))
        }
        raiz.addView(estado)
        diag = TextView(this).apply {
            text = ""; textSize = 10f; maxLines = 2
            ellipsize = android.text.TextUtils.TruncateAt.END
            setTextColor(Color.rgb(156, 163, 175)); setPadding(0, dp(1), 0, dp(2))
        }
        raiz.addView(diag)
        val scroll = ScrollView(this)
        lista = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        scroll.addView(lista)
        raiz.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        // WebView em tamanho real ATRÁS do conteúdo opaco. Antes era GONE 1x1:
        // sem layout, document.body.innerText vem vazio e a app ficava em
        // "0 jogos / a ler" para sempre. Agora renderiza como um navegador.
        web = WebView(this).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.loadWithOverviewMode = true
            settings.useWideViewPort = true
            settings.mediaPlaybackRequiresUserGesture = false
            settings.userAgentString = "Mozilla/5.0 (Linux; Android 14; SM-S918B) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"
            settings.databaseEnabled = true
            settings.cacheMode = android.webkit.WebSettings.LOAD_DEFAULT
            isFocusable = false
            isClickable = false
            CookieManager.getInstance().setAcceptCookie(true)
            CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
            addJavascriptInterface(Ponte(), "PlacardLive")
            webViewClient = object : WebViewClient() {
                override fun onPageFinished(view: WebView, url: String) {
                    // Não depender disto para extrair (pode nunca disparar
                    // numa SPA com websocket): as extrações progressivas são
                    // agendadas em ler(). Aqui só uma leitura extra rápida.
                    val g = geracao
                    handler.postDelayed({ if (g == geracao && aLer) extrair(90, false) }, 1500)
                }
                override fun onPageStarted(view: WebView, url: String, favicon: android.graphics.Bitmap?) {
                    ultimoDiag = "a carregar: $url"
                    mostrarDiag(ultimoDiag)
                }
                override fun onReceivedError(view: WebView, req: WebResourceRequest, err: WebResourceError) {
                    if (req.isForMainFrame) falhar("Sem ligação ao Placard. A tentar outra vez…")
                }
                override fun onReceivedHttpError(view: WebView, req: WebResourceRequest, resp: WebResourceResponse) {
                    if (req.isForMainFrame && resp.statusCode >= 400)
                        falhar("O Placard respondeu ${resp.statusCode}. A tentar outra vez…")
                }
            }
        }
        val moldura = FrameLayout(this)
        moldura.addView(web, FrameLayout.LayoutParams(-1, -1))
        moldura.addView(raiz, FrameLayout.LayoutParams(-1, -1))
        setContentView(moldura)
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
        if (::web.isInitialized) web.destroy()
        super.onDestroy()
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun mostrarDiag(texto: String) {
        diag.text = texto
        diag.visibility = if (jogos.isEmpty() && texto.isNotEmpty()) View.VISIBLE else View.GONE
    }

    private fun ler(forcar: Boolean = false) {
        if (aLer && !forcar) return
        aLer = true
        val g = ++geracao
        estado.text = "A ler os jogos ao vivo do Placard…"
        // Rota direta da lista ao vivo (antes abria a página inicial e
        // tentava clicar em "ao vivo", o que falhava). noSW=1 desliga o
        // service worker do feed Playtech/Mojito, que na WebView pode
        // bloquear os dados; sem ele a ligação é direta por socket.
        web.loadUrl("https://www.placard.pt/apostas/inplay?noSW=1")
        // Extrações progressivas desde o início, SEM esperar pelo
        // onPageFinished: numa SPA Playtech com websocket esse evento pode
        // nunca disparar, e era isso que fazia a leitura morrer sempre no
        // timeout sem uma única extração. A última (55s) conclui com
        // diagnóstico do que a página devolveu.
        for (espera in listOf(800L, 1600L, 2500L, 4000L, 6000L)) {
            handler.postDelayed({ if (g == geracao && aLer) aceitarCookies() }, espera)
        }
        for ((tentativa, espera) in listOf(3000L, 7000L, 12000L, 20000L, 32000L, 45000L, 55000L).withIndex()) {
            handler.postDelayed({ if (g == geracao && aLer) extrair(tentativa, tentativa == 6) }, espera)
        }
        handler.postDelayed({
            if (g == geracao && aLer) falhar("A leitura demorou demasiado. A tentar outra vez… [$ultimoDiag]")
        }, 65000)
    }

    private fun agendarProxima(ms: Long) {
        handler.postDelayed({ if (!aLer) ler() }, ms)
    }

    private fun concluir(mensagem: String) {
        aLer = false
        ultimaLeitura = System.currentTimeMillis()
        estado.text = mensagem
        desenhar()
        agendarProxima(45000)
    }

    private fun falhar(mensagem: String) {
        if (!aLer) return
        aLer = false
        geracao++
        falhasSeguidas++
        estado.text = mensagem
        desenhar()
        // Retry automático com espera crescente: 15s, 30s, depois 60s.
        agendarProxima(when (falhasSeguidas) { 1 -> 15000L; 2 -> 30000L; else -> 60000L })
    }

    // Aceitar cookies/idade de forma eficaz. O banner do Placard é
    // Playtech: contentor CookiesRegulationMessage__buttons (hash muda),
    // 1.º botão = Aceitar, 2.º = essenciais, 3.º = personalizar.
    // O clique antigo procurava texto em div/span e acertava no contentor,
    // não no botão — por isso a página ficava presa no banner (1728 car.).
    private fun aceitarCookies() {
        val js = """
        (function(){
          function visivel(e){ if(!e) return false; var r=e.getBoundingClientRect();
            return r.width>0 && r.height>0 && getComputedStyle(e).visibility!=='hidden' && getComputedStyle(e).display!=='none'; }
          function clicarReal(e){ if(!visivel(e)) return false;
            try{ e.scrollIntoView({block:'center'}); }catch(x){}
            ['pointerdown','mousedown','pointerup','mouseup','click'].forEach(function(t){
              try{ e.dispatchEvent(new MouseEvent(t,{bubbles:true,cancelable:true,view:window})); }catch(x){} });
            try{ e.click(); }catch(x){}
            return true; }
          var seletores=[
            '#onetrust-accept-btn-handler','#accept-recommended-btn-handler',
            '[class*="CookiesRegulationMessage__buttons"] button:first-of-type',
            '[class*="CookiesRegulationMessage__buttons"] [class*="Button__btn"]:first-of-type',
            '[class*="cookies_regulation"] button:first-of-type',
            '[class*="CookiesRegulation"] button:first-of-type',
            '[id*="cookie" i] button[class*="accept" i]','[class*="cookie" i] button[class*="accept" i]'
          ];
          for (var i=0;i<seletores.length;i++){
            var e=document.querySelector(seletores[i]);
            if (clicarReal(e)) return 'seletor:'+seletores[i];
          }
          var botoes=[].slice.call(document.querySelectorAll('button,a,[role=button],input[type=button],input[type=submit]'));
          var cand=botoes.filter(function(e){
            var t=((e.innerText||e.textContent||e.value||'')+'').trim();
            return visivel(e) && t.length>0 && t.length<50 &&
              /^(aceitar( todos| tudo)?|concordo|permitir( todos)?|ok|tenho mais de 18.*|mais de 18.*|confirmar( idade)?)$/i.test(t);
          }).sort(function(a,b){
            return ((a.innerText||'').trim().length)-((b.innerText||'').trim().length); });
          if (cand.length && clicarReal(cand[0])) return 'texto:'+((cand[0].innerText||'').trim());
          return 'sem-botao';
        })()
        """.trimIndent()
        web.evaluateJavascript(js) { r ->
            val limpo = r?.trim('"') ?: "?"
            if (limpo != "sem-botao" && limpo != "null") {
                ultimoDiag = "cookies: $limpo"
                mostrarDiag(ultimoDiag)
            }
        }
    }

    private fun extrair(tentativa: Int, ultima: Boolean) {
        aceitarCookies()
        val js = """
        (function(){
          try {
            var els=[].slice.call(document.querySelectorAll('a,button,[role=tab],[role=button]'));
            function clicar(re){var e=els.find(function(x){var t=(x.innerText||x.textContent||'').trim(); return t.length<60 && re.test(t)}); if(e){e.click(); return true;} return false;}
            if ($tentativa >= 1) { clicar(/^futebol(\s*\(\d+\))?$/i); }
            window.scrollTo(0, document.body ? document.body.scrollHeight : 0);
            var t = document.body ? (document.body.innerText || '') : '';
            if (t.length < 200 && document.body) t = document.body.textContent || t;
            var banner = /utilizamos cookies|ajuda-nos a melhorar/i.test(t) ? ' | BANNER-COOKIES' : '';
            var d = document.title + ' | ' + document.readyState + ' | ' + t.length + ' car.' + banner + ' | ' +
                    t.replace(/\s+/g,' ').slice(0,140);
            PlacardLive.dados(t, location.href, $ultima, d);
          } catch(e) { PlacardLive.dados('', location.href, $ultima, 'erro JS: ' + e.message); }
        })()
        """.trimIndent()
        web.evaluateJavascript(js, null)
    }

    inner class Ponte {
        @JavascriptInterface
        fun dados(texto: String, url: String, ultima: Boolean, diagnostico: String) {
            val lidos = analisar(texto)
            runOnUiThread {
                ultimoDiag = diagnostico
                mostrarDiag(diagnostico)
                if (!aLer) return@runOnUiThread
                when {
                    lidos.isNotEmpty() -> {
                        jogos = lidos
                        falhasSeguidas = 0
                        concluir("${lidos.size} jogos ao vivo · leitura das ${hora()}")
                    }
                    semJogosAoVivo(texto) -> {
                        jogos = emptyList()
                        falhasSeguidas = 0
                        concluir("Sem jogos de futebol ao vivo agora no Placard · leitura das ${hora()}")
                    }
                    ultima -> {
                        // Última tentativa sem jogos: concluir com o
                        // diagnóstico completo do que a página devolveu,
                        // para a próxima iteração ser certeira.
                        jogos = emptyList()
                        concluir("Sem jogos lidos às ${hora()}. Diagnóstico abaixo.")
                    }
                    else -> estado.text = "A ler os jogos ao vivo do Placard…"
                }
            }
        }
    }

    private fun hora(): String =
        java.text.SimpleDateFormat("HH:mm", java.util.Locale("pt", "PT")).format(java.util.Date())

    private fun semJogosAoVivo(texto: String): Boolean =
        Regex("(?i)futebol\\s*\\(0\\)|sem (eventos|jogos)[^\\n]{0,40}(ao vivo|direto)|nenhum evento|não há (eventos|jogos)")
            .containsMatchIn(texto)

    // Parser honesto e tolerante do texto visível: procura três quotas
    // decimais seguidas (1 X 2) e, nas linhas anteriores, minuto, resultado
    // e duas equipas. Só aceita jogos completos; nada é inventado.
    private fun analisar(texto: String): List<Jogo> {
        val linhas = texto.lines().map { it.trim() }.filter { it.isNotEmpty() }
        val resultado = mutableListOf<Jogo>()
        val quota = Regex("^\\d+[.,]\\d{2}$")
        val minutoRe = Regex("^(\\d{1,3})\\s*(?:['’′]|:\\d{2})$")
        val parteRe = Regex("(?i)^(1|2)\\.?ª?\\s*parte$")
        val placarRe = Regex("^(\\d+)\\s*[-–:]\\s*(\\d+)$")
        val ignorar = Regex("(?i)^(ao vivo|em direto|live|futebol|placard|entrar|registar|regista-te|apostar|apostas|início|menu|pesquisar|todos|hoje|amanhã|1|x|2|1x2|resultado final|mais mercados|ver mais)$")
        fun equipa(l: String) = l.length in 2..45 && !quota.matches(l) && !minutoRe.matches(l) &&
            !placarRe.matches(l) && !ignorar.matches(l) && l.any { it.isLetter() } &&
            !l.contains("€") && !l.contains("·") && !Regex("^\\d").containsMatchIn(l) &&
            !Regex("(?i)cookies|apostas desportivas|utilizamos").containsMatchIn(l)
        var grupo = "Futebol ao vivo"
        var i = 0
        while (i < linhas.size) {
            val l = linhas[i]
            if (l.length in 4..60 && !quota.matches(l) && l.contains("·")) grupo = l
            if (i + 2 < linhas.size && quota.matches(linhas[i]) && quota.matches(linhas[i + 1]) && quota.matches(linhas[i + 2])) {
                // Janela anterior às quotas: minuto, placar e equipas.
                val janela = linhas.subList(max(0, i - 8), i)
                var minuto: Int? = null; var gc: Int? = null; var gf: Int? = null
                val equipas = mutableListOf<String>()
                for (w in janela) {
                    val m = minutoRe.find(w); val pl = placarRe.find(w); val pa = parteRe.find(w)
                    // "Casa - Fora" numa só linha, formato habitual do Placard.
                    val dupla = Regex("^(.{2,40}?)\\s+[-–]\\s+(.{2,40})$").find(w)
                    when {
                        m != null -> minuto = m.groupValues[1].toIntOrNull()
                        pa != null && minuto == null -> minuto = if (pa.groupValues[1] == "1") 30 else 70
                        pl != null -> { gc = pl.groupValues[1].toInt(); gf = pl.groupValues[2].toInt() }
                        dupla != null && equipa(dupla.groupValues[1]) && equipa(dupla.groupValues[2]) -> {
                            equipas.add(dupla.groupValues[1].trim()); equipas.add(dupla.groupValues[2].trim())
                        }
                        equipa(w) -> equipas.add(w)
                    }
                }
                if (minuto != null && gc != null && gf != null && equipas.size >= 2) {
                    val casa = equipas[equipas.size - 2]; val fora = equipas[equipas.size - 1]
                    resultado.add(Jogo(grupo, casa, fora, minuto, gc, gf,
                        linhas[i].replace(',', '.').toDouble(),
                        linhas[i + 1].replace(',', '.').toDouble(),
                        linhas[i + 2].replace(',', '.').toDouble()))
                    i += 3; continue
                }
            }
            i++
        }
        // Formato numa linha: "Casa 1 - 0 Fora 67' 1.85 3.40 4.20"
        val inline = Regex("^(.{2,40}?)\\s+(\\d+)\\s*[-–]\\s*(\\d+)\\s+(.{2,40}?)\\s+(\\d{1,3})['’]\\s+(\\d+[.,]\\d{2})\\s+(\\d+[.,]\\d{2})\\s+(\\d+[.,]\\d{2})$")
        for (l in linhas) {
            val m = inline.find(l) ?: continue
            resultado.add(Jogo(grupo, m.groupValues[1].trim(), m.groupValues[4].trim(),
                m.groupValues[5].toInt(), m.groupValues[2].toInt(), m.groupValues[3].toInt(),
                m.groupValues[6].replace(',', '.').toDouble(),
                m.groupValues[7].replace(',', '.').toDouble(),
                m.groupValues[8].replace(',', '.').toDouble()))
        }
        return resultado.distinctBy { it.casa + "|" + it.fora }
            .filter { it.quotaCasa > 1.0 && it.quotaEmpate > 1.0 && it.quotaFora > 1.0 && it.minuto in 0..130 }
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
        diag.visibility = if (jogos.isEmpty() && diag.text.isNotEmpty()) View.VISIBLE else View.GONE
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
