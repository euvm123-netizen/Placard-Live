# Placard Live

Aplicativo Android de análise dos jogos de futebol ao vivo do Placard.

- Lista compacta agrupada por campeonato/país, retângulos mínimos.
- Probabilidade de golo nos próximos 20 minutos por equipa (verde a maior, vermelho a menor), calculada das quotas 1X2 com modelo de Poisson.
- Linha da parte a decorrer: equipa que vai ganhar a parte, resultado previsto e probabilidade desse resultado.
- Relógio no cantinho a contar desde a última leitura; botão **Atualizar**.
- Luz verde pequena a piscar quando a probabilidade de golo em 20 minutos é 35% ou mais.

## Honestidade dos dados

O Placard não oferece API pública. A app lê a página pública do Placard numa WebView invisível, como um navegador, e só mostra jogos que consiga ler com equipas, minuto, resultado e quotas reais. Se a leitura falhar, a lista fica vazia e o relógio mostra a idade verdadeira dos dados. Nenhuma percentagem é inventada e nenhuma é garantia de resultado — confirma sempre no Placard antes de apostar.

## Instalar

1. Abre o separador **Actions** deste repositório.
2. Abre a execução **Compilar APK** mais recente com sucesso.
3. Descarrega o artefacto **placard-live-apk** e extrai `app-debug.apk`.
4. No telemóvel, abre o APK e aceita instalar aplicações de fontes desconhecidas, se o Android pedir.

## Compilar localmente

Requer JDK 17, Android SDK 34 e Gradle 8.9: `gradle assembleDebug`.
