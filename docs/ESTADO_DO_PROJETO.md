# Estado do projeto Jarvis Mobile (para continuar em outra IA)

Versão atual: 1.27.0 (navegador com downloads, apps e janelas flutuantes; antes, v1.26.0: widgets da tela inicial com a casa do robô; antes, v1.25.0: widget Casa do robô no app; antes, v1.24.0: robô ao vivo no pop-up; antes, v1.23.0: streaming + várias ações numa frase; antes, v1.22.0 protocolos, v1.21.0 tela explicada, v1.20.0 widget). Antes: 1.19.0 (Acessibilidade: ler a tela, clicar, digitar, rolar e botões do sistema; antes, v1.18.0: música, brilho, silencioso, e-mail, Play Store). Stack: Kotlin + Jetpack Compose, Gemini Flash, APK pelo GitHub Actions, testado no Galaxy A04.
Regras do dono: uma etapa por vez; entregar só os arquivos novos/modificados; economizar tokens; app leve para o A04; interface só o núcleo, sem textos soltos; todo fala tem pop-up.

## Já feito (até a v1.13.0)
- v1.25.0: widget "Casa do robô" no app (RoboCasaWidget em RoboCam.kt + modo ?casa do site do robô). Escrito sem compilar e sem testar o 3D.
- v1.24.0: pop-up com a câmera do robô (RoboCam.kt + assets/robo/). Pedidos de programar, escrever e pesquisar abrem o robô trabalhando no computador (WebView com o site rob-ao-vivo em modo ?jarvis). Escrito sem compilar e sem testar o 3D.
- v1.23.0: resposta em streaming (SpeechStreamer.kt, GeminiService.kt, MainActivity.kt) e várias ações numa frase (Tools.multi/many, campo `ferramentas`). Escrito sem compilar.
- v1.0 a v1.12: conversa por voz contínua, interrupção, personalidade de mordomo, memória local, pop-ups, agenda, clima, câmera/QR, Olho de Deus, modo bom dia, notificações, Obsidian, Alexandria, leitura de arquivos, 20+ APIs sem chave, modo investigue, modo desenvolvedor (HUD), trechos do iTunes.
- v1.19.0: serviço de Acessibilidade (JarvisAccessibilityService.kt), comandos de tela em Tools.kt, cadeia "abrir X e clicar em Y". Escrito sem compilar.
- v1.18.0: música (teclas de mídia), brilho/rotação, silencioso/vibrar, e-mail pronto, Play Store, mais atalhos de configurações. Escrito sem compilar.
- v1.17.0 (Etapa 5): EnergyRing removido, CHANGELOG reorganizado (sem duplicados, em ordem, séries etiquetadas), README e docs atualizados. Nenhum comportamento mudou.
- v1.16.0 (Etapa 4): modos cinema/foco/dormir/estudo/normal, lembretes por voz, ligar e mandar mensagem para contatos, status do celular.
- v1.15.0 (Etapa 3): Gemini escolhe as ferramentas do celular sozinho (campo `ferramenta`) e memória com busca semântica (Semantic.kt).
- v1.14.0 (Etapa 2): fundo holográfico, moldura holográfica nas janelas (agenda, clima, QR, Olho de Deus) e pop-ups holográficos (Holo.kt, Popups.kt).
- v1.13.0: núcleo holográfico (Holo.kt) e ferramentas do celular (Tools.kt): timer, alarme, lanterna, bateria, volume, abrir app, rota, busca Google/YouTube, atalhos de configurações. Correção de erro "microfone ocupado".

## Falta fazer (plano das próximas etapas)
- Etapa 3 concluída na v1.23.0: resposta em streaming (frase a frase) e várias ferramentas numa só frase.
- Etapa 4 (parte que ficou para depois): câmera com gestos; resumo proativo falado sem pedir (alerta de bateria baixa etc.); mensagens no Instagram.
- Etapa 5 concluída (v1.17.0). As etapas da "Super Jarvis" terminaram; o que sobrou está nas listas acima.

## Pendências conhecidas
- Robô ao vivo: testar no A04 (fluidez do 3D no WebView, enquadramento da câmera, se a tela do monitor está legível). Para funcionar offline, colocar three.module.min.js (r160) em assets/robo/. Ideia: o Gemini escolher quando abrir o robô (hoje é por palavras-chave) e o robô avisar "pronto" quando o Jarvis terminar de falar (hoje é por tempo).
- Testar no celular: volume/modos enquanto o app silencia o canal de música para ouvir (pode precisar de ajuste); modo foco/dormir só silencia notificações depois de liberar o acesso "Não perturbe".
- Etapa 2 também escrita sem compilar. Se o Actions falhar, mandar o log.
- Janelas do modo bom dia (carregando) e câmera ainda sem a moldura holográfica.
- O código desta etapa foi escrito sem compilar (sem Android SDK no ambiente). Se o GitHub Actions acusar erro, mandar o log para corrigir.
- Bugs do dono ainda não listados: ele deve dizer quais vê na prática (travas, falhas de voz, telas).
