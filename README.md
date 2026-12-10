# Universal Remote (Android — Kotlin + Jetpack Compose)

Aplicativo Android nativo para controle real de Smart TVs via **Wi-Fi (rede local)** e **Infravermelho (ConsumerIrManager)**.

## Funcionalidades Implementadas

- **Descoberta Real na Rede Local**: SSDP (`239.255.255.250:1900`), análise de XML UPnP, mDNS (`NsdManager`) para Android TV / Google TV e verificação TCP por IP manual.
- **Protocolos Reais por Marca**:
  - **Samsung Smart TV** (Tizen 2016+ WebSocket `8001` / WSS `8002` + token salvo)
  - **LG Smart TV** (webOS SSAP `3000`/`3001`, client-key e troca direta `ssap://tv/switchInput`)
  - **Android TV / Google TV / TCL Google TV** (Remote Protocol v2 TLS `6466`/`6467` com pareamento Polo SHA-256 e certificado no Android Keystore)
  - **Roku TV / TCL Roku / Hisense Roku** (External Control Protocol HTTP `8060`)
  - **Sony BRAVIA** (IP Control / SOAP IRCC + JSON-RPC com `X-Auth-PSK` na porta `80`)
  - **Philips Smart TV** (JointSpace API v6 HTTP `1925` / HTTPS `1926`)
  - **Hisense VIDAA** (MQTT `36669` legado e detecção honesta de modelos TLS/certificado)
  - **Wake-on-LAN**: Magic Packet UDP na porta `9` quando o MAC da TV é informado.
- **Infravermelho (IR)**: Usa `ConsumerIrManager` real com formas de onda NEC, Samsung32 e Sony SIRC. Caso o aparelho não tenha emissor IR de hardware, o app exibe exatamente essa limitação sem simular sinais.
- **Recursos Extras**:
  - Controle direcional (D-Pad), volume/canal, reprodução, entradas diretas **HDMI 1–4 / TV** e atalhos de aplicativos.
  - **Teclado virtual com ditado por voz** (`RecognizerIntent.ACTION_RECOGNIZE_SPEECH`, sem exigir permissão `RECORD_AUDIO`).
  - **Temporizador para desligar (Sleep Timer)** com contagem regressiva ao vivo e envio automático do comando Desligar.
  - **Rotinas de 1 toque** (Modo Cinema, Hora do Jogo, Música na TV, Dormir Rápido e rotinas personalizadas salvas localmente).
  - **Mini-controle na barra de notificações** (com pedido em tempo de execução de `POST_NOTIFICATIONS` no Android 13+) e **Widget para a Tela Inicial** (`AppWidgetProvider`) com reconexão automática à TV principal salva.
  - **Armazenamento Local Seguro**: Tokens de pareamento e chaves PSK criptografados com AES-256-GCM no Android Keystore (Room + DataStore).

## Requisitos na TV para Funcionar na Prática

- Celular e TV devem estar na **mesma rede Wi-Fi** (sem isolamento de clientes/AP isolation no roteador).
- Na primeira conexão:
  - **Samsung / LG**: aceite o pop-up de autorização que aparece na tela da TV.
  - **Android TV / Google TV**: digite no app o código hexadecimal exibido na tela da TV.
  - **Sony BRAVIA**: ative *Controle de IP* e defina uma *Chave Pré-Compartilhada (PSK)* nas configurações de rede da TV.
  - **Roku TV**: mantenha *Controle por aplicativos móveis* ativado em *Sistema > Configurações avançadas de sistema*.

## Como Gerar e Baixar o APK Direto pelo GitHub

Este projeto já inclui o fluxo automático `.github/workflows/build-apk.yml`:
1. Envie o projeto para o seu repositório no GitHub (branch `main` ou `master`).
2. Abra a aba **Actions** no repositório do GitHub e aguarde a execução **Gerar APK Android** concluir.
3. Clique na execução finalizada e baixe o arquivo **UniversalRemote-APK** na seção **Artifacts** (descompacte o `.zip` para instalar o `app-debug.apk` no celular).

## Como Compilar Localmente após Clonar

1. Caso não exista `debug.keystore` na raiz (ele fica fora do Git via `.gitignore`), gere-o a partir de `debug.keystore.base64` ou com `keytool`:
   ```bash
   base64 -d debug.keystore.base64 > debug.keystore || keytool -genkeypair -keystore debug.keystore -storepass android -alias androiddebugkey -keypass android -keyalg RSA -keysize 2048 -validity 10000 -dname "CN=Android Debug,O=Android,C=US"
   ```
2. Compile o APK de debug e execute os testes automatizados:
   ```bash
   ./gradlew assembleDebug
   ./gradlew :app:testDebugUnitTest
   ```
