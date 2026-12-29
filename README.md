# Placard Live

Aplicativo Android nativo e leve de análise de jogos de futebol — sem WebView,
sem serviço em segundo plano, sem base semente pesada. Todo o trabalho de rede
e de base de dados corre fora da thread principal e a lista recicla linhas,
para não travar mesmo com centenas de jogos.

## Ecrã e navegação

- Três secções navegáveis por **deslize horizontal** e por toque nos
  separadores: **Pré-jogo**, **Ao vivo** e **Terminados**, com transição
  suave e sem bloquear a lista vertical.
- Ao vivo: número de jogos e lista compacta agrupada por campeonato/país,
  retângulos mínimos verde/vermelho com probabilidade de golo nos próximos
  20 minutos («X% 20 min»), linha da parte a decorrer, linha
  **Fixa/Adaptada** e pontinho verde pequeno a piscar quando a probabilidade
  é 35% ou mais. Tocar num jogo abre a análise detalhada.
- Pré-jogo: jogos do dia ainda não começados, com hora, quotas e previsão
  registada. Terminados: resultado final (e intervalo, quando a fonte o dá)
  ao lado da previsão que tinha sido feita.
- Relógio no cantinho a contar desde a última atualização: **volta a zero a
  cada atualização**, automática ou forçada.
- Botão **Atualizar** com estados reais: preto (normal), verde
  «A atualizar…» durante a leitura, verde «Atualizado ✓» breve no fim.
  Ao clicar, força leitura imediata, mesmo com uma em curso.
- Atualização automática contínua ao vivo (cada 30 segundos; pré-jogo e
  terminados a cada 5 ciclos), leituras encadeadas sem sobreposição,
  timeouts e tentativas com espera crescente em caso de falha.

## Base de dados e aprendizagem

Base local SQLite no telemóvel, atualizada continuamente:

- `matches` — jogos pré-jogo, ao vivo e terminados, com resultados.
- `predictions` — previsões pré-jogo diárias, previsão **fixa** (primeira
  leitura ao vivo, nunca muda) e **adaptada** (atualiza a cada leitura).
- `team_stats` — jogos, golos marcados e sofridos por equipa, somados uma
  única vez quando cada jogo termina.

As probabilidades vêm das quotas 1X2 com modelo de Poisson, ajustadas pelos
factores históricos de ataque/defesa de cada equipa na base local
(encolhimento para a média enquanto há poucos jogos, factores limitados).
Ao tocar num jogo vê-se o estado da base e quantas previsões já foram
avaliadas contra resultados reais. **A precisão não está medida como
garantia** e nenhuma percentagem promete resultado.

Nota: a fonte não publica cartões, por isso a app diz «sem informação» em
vez de inventar contagens.

## Honestidade dos dados

O Placard/Playtech não oferece API pública da lista ao vivo: a página é uma
aplicação com websocket e a leitura por WebView ficava presa no banner/shell
(versões 1.0–1.6). A app lê por HTTP a fonte pública Live2Sport (JSON
gratuito, sem chave), com jogos pré-jogo, ao vivo e terminados, resultado,
minuto e quotas 1X2 de mercado. Só aparecem jogos com dados completos; nada
é inventado.

**As quotas são de mercado, não são as quotas do Placard, e a lista pode não
coincidir jogo a jogo com a do Placard.** Confirma sempre no Placard antes
de apostar. A app não coloca apostas nem entra em contas: gera e regista
previsões e resultados para aprendizagem local.

## Instalar

1. Abre o separador **Actions** deste repositório.
2. Abre a execução **Compilar APK** mais recente com sucesso.
3. Descarrega o artefacto **placard-live-apk** e extrai `app-debug.apk`.
4. No telemóvel, abre o APK e aceita instalar aplicações de fontes
   desconhecidas, se o Android pedir.

## Compilar localmente

Requer JDK 17, Android SDK 34 e Gradle 8.9: `gradle assembleDebug`.
