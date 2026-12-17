# Placard Live

Aplicativo Android de análise de jogos de futebol ao vivo.

- Lista compacta agrupada por campeonato/país, retângulos mínimos.
- Probabilidade de golo nos próximos 20 minutos por equipa (verde a maior, vermelho a menor), calculada das quotas 1X2 com modelo de Poisson.
- Linha da parte a decorrer: equipa que vai ganhar a parte, resultado previsto e probabilidade desse resultado.
- Relógio no cantinho a contar desde a última leitura; botão **Atualizar**.
- Luz verde pequena a piscar quando a probabilidade de golo em 20 minutos é 35% ou mais.

## Honestidade dos dados

O Placard/Playtech não oferece API pública da lista ao vivo: a página é uma aplicação com websocket e a leitura por WebView ficava presa no banner/shell, sem entregar jogos (versões 1.0-1.6). Desde a 1.7 a app lê diretamente por HTTP a fonte pública Live2Sport (JSON gratuito, sem chave), que publica jogos de futebol ao vivo com resultado, minuto e quotas 1X2 de mercado. Só aparecem jogos com minuto, resultado e quotas completos; nada é inventado.

**As quotas são de mercado, não são as quotas do Placard, e a lista pode não coincidir jogo a jogo com a do Placard.** Nenhuma percentagem é garantia de resultado — confirma sempre no Placard antes de apostar.

## Instalar

1. Abre o separador **Actions** deste repositório.
2. Abre a execução **Compilar APK** mais recente com sucesso.
3. Descarrega o artefacto **placard-live-apk** e extrai `app-debug.apk`.
4. No telemóvel, abre o APK e aceita instalar aplicações de fontes desconhecidas, se o Android pedir.

## Compilar localmente

Requer JDK 17, Android SDK 34 e Gradle 8.9: `gradle assembleDebug`.
