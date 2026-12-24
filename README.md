# Super Jarvis Dynamic

Jarvis Mobile completo + barra dinâmica sobre os outros apps.

Abra o ícone **Jarvis Island**, libere as permissões e a barra aparece no topo.

Comandos (texto ou 🎤): `play`, `pausar`, `próxima`, `anterior`, `ler mensagens`, `responder <texto>`, `enviar`, `cancelar`. Qualquer outro pedido abre o Jarvis completo.

---

# Jarvis Mobile

Assistente de voz pessoal para Android, inspirado no J.A.R.V.I.S. dos filmes do Homem de Ferro. Você diz **"Jarvis"**, ele escuta, responde em voz alta e mostra o que disse em pop-ups estilo janela. Feito em **Kotlin + Jetpack Compose**, com o **Gemini** como cérebro e várias APIs públicas gratuitas para respostas rápidas.

> Projeto pessoal, testado num Samsung Galaxy A04. A interface é mínima de propósito: um núcleo holográfico animado (estilo reator arc) e o horário. A conversa é só por voz. Versão atual: **1.17.0**.

## Recursos

**Conversa**
- Ativação por voz: o microfone fica aberto e o Jarvis acorda quando você diz "Jarvis" (reconhece variações como "Jarves", "Garvis" e "Javis"). Também dá para falar o comando junto: "Jarvis, que horas são".
- Conversa contínua: depois de responder, ele volta a ouvir. Fica 12 s em silêncio e volta ao descanso. "Jarvis desligar" encerra.
- Interrupção por voz: enquanto ele fala, diga "Jarvis", "pare", "espera", "calma", "silêncio" ou "chega". Tocar no núcleo também interrompe; segurar para tudo.
- Personalidade de mordomo de IA: cortês, formal, humor discreto, trata você por "senhor" (mude em `Personality.kt`, constante `ADDRESS`).
- Memória permanente no aparelho: "salva esse projeto", "esquece o projeto X" (60 memórias de até 800 caracteres). A busca é por semelhança (TF-IDF, sem internet), então ele acha a memória certa mesmo com palavras diferentes.
- Respostas curtas por padrão; peça "explica melhor" para mais detalhe.
- Modo investigue: "investigue buracos negros" monta um dossiê falado, em várias partes, com pop-ups e fotos.

**Ferramentas do celular** (resolvidas no app, sem Gemini; o Gemini também escolhe a ferramenta certa quando o pedido vem em linguagem natural)
- Timer e alarme: "timer de 5 minutos", "meia hora", "alarme para as 7h30", "me acorda às 6 da manhã".
- Lembretes: "me lembra de pegar as chaves em 10 minutos" ou "me lembra de ligar pro João às 15h".
- Lanterna, bateria, volume ("volume em 50", "volume no máximo") e "status" (hora, bateria e memória livre).
- Abrir app pelo nome ("abrir WhatsApp"), rota no mapa ("como chegar em Campina Grande"), busca no Google ou YouTube e atalhos de configurações (Wi-Fi, Bluetooth, modo avião).
- Contatos: "ligar para Mãe" abre o discador; "mandar mensagem para Mãe dizendo chego em 10 minutos" deixa a mensagem pronta no WhatsApp (ou SMS) e você só confirma o envio.
- Modos: "modo cinema", "modo foco" (ou estudo), "modo dormir" e "modo normal" ajustam volume e notificações (as notificações exigem liberar o acesso "Não perturbe").

**Janelas e visão**
- Casa do robô: "abrir a casa do robô" põe um cartãozinho no canto da tela com o quarto do robô ao vivo (o que ele está fazendo agora). Toque para aumentar, ✕ para fechar; "fechar a casa do robô" também fecha.
- Robô ao vivo: quando você pede para programar, escrever ou pesquisar ("cria um app de lista de compras", "escreve um e-mail pedindo folga", "pesquise sobre buracos negros", "investigue X"), abre um pop-up com a câmera do robô sentado no computador. Ele digita código, lê resultados de pesquisa ou escreve um texto enquanto o Jarvis responde, comemora ao terminar e o pop-up fecha sozinho (ou toque no ✕). Comandos do celular (timer, lanterna, abrir app...) não abrem o robô.
- Interface holográfica: fundo, moldura nas janelas (agenda, clima, QR, Olho de Deus) e pop-ups em estilo projeção.
- Agenda: "abrir agenda" mostra o mês e os feriados do Brasil. Por voz: "cria agenda dia 20 às 15h, dentista", "apaga a agenda do dentista", "ver agendas de hoje".
- Clima: "abrir clima" mostra temperatura, máxima, mínima e chance de chuva (Open-Meteo).
- Câmera: "abrir câmera" tira uma foto e o Gemini descreve e lê o texto. "ler QR code" lê QR; se for Pix, copia o código e abre o Nubank para você confirmar.
- QR code: "gerar QR code do link github.com" abre uma janela com a imagem.
- Olho de Deus: mapa-múndi com aviões ao vivo, terremotos das últimas 24 h, Estação Espacial Internacional e fotos da NASA.

**Rotinas e integrações**
- Modo bom dia (7h às 9h, uma vez por dia; "modo bom dia" testa a qualquer hora): música, clima, agenda, notificações, notícias do G1, dólar e Bitcoin, versículo e uma frase do dia.
- Notificações: "ler notificações" diz quantas são e resume as principais, sem Gemini.
- Obsidian: "conectar Obsidian", "salve no Obsidian: comprar cabo USB", "procure no Obsidian sobre reunião". O Jarvis também anota sozinho no cofre e mantém um diário do dia.
- Leitura de arquivos: "ler arquivo" abre o seletor e o Jarvis resume o que você escolher (veja abaixo).
- Trechos de 30 segundos: "toca um trecho de Evidências" (iTunes).

### Leitura de arquivos

| Tipo | Formatos | Como é lido |
|---|---|---|
| Imagem | JPG, PNG, WEBP, HEIC, GIF, BMP | Reduzida no celular e enviada ao Gemini |
| PDF e áudio | PDF; MP3, WAV, M4A, AAC, OGG, OPUS, FLAC, AIFF | Enviados direto ao Gemini (até 10 MB) |
| Documentos | DOCX, XLSX, PPTX, ODT, ODS, ODP, RTF, HTML | Texto extraído no celular |
| Texto e código | TXT, MD, CSV, JSON, XML, LOG e código | Lido direto (até 30 mil caracteres) |

Não lê DOC, XLS e PPT antigos nem vídeos; nesses casos o Jarvis avisa.

## Consultas por APIs públicas (sem Gemini)

Estas perguntas são respondidas direto por APIs gratuitas e sem chave. Se algo falhar, o Gemini responde no lugar.

| Assunto | API | Exemplo |
|---|---|---|
| Definições | Wikipédia (pt) | "quem foi Santos Dumont" |
| População | IBGE | "população de Campina Grande" |
| Deputados | Câmara dos Deputados | "deputados da Paraíba" |
| Feriados | BrasilAPI | janela da agenda |
| Clima | Open-Meteo | "abrir clima" |
| Tradução | MyMemory | "como se diz obrigado em inglês" |
| Países | REST Countries | "capital da França" |
| Livros | Open Library | "quem escreveu Dom Casmurro" |
| Séries | TVmaze | "nota da série Dark" |
| Animes | Jikan (MyAnimeList) | "fale sobre o anime Naruto" |
| Animes e mangás | AniList | "quantos capítulos tem o mangá Berserk" |
| Notícias de tecnologia | Hacker News | "notícias do Hacker News" |
| Lugares perto | Overpass (OpenStreetMap) | "onde tem farmácia perto" |
| QR code | QR Server | "gerar QR code do link ..." |
| Músicas e álbuns | iTunes Search | "quem canta Evidências" |
| Times e jogadores | TheSportsDB | "próximo jogo do Corinthians" |
| Fórmula 1 | OpenF1 | "quem ganhou o último GP" |
| Pokémon | PokéAPI | "pokémon Pikachu" |
| Fotos espaciais | NASA Images | aba NASA do Olho de Deus |
| Aviões, terremotos, ISS | adsb.lol, USGS, wheretheiss.at | "abrir Olho de Deus" |
| Dólar e Bitcoin | AwesomeAPI | modo bom dia |
| Versículo | bible-api.com | modo bom dia |

## Como compilar (GitHub Actions)

O APK é gerado pelo GitHub Actions, sem precisar de Android Studio.

1. **Segredo da chave Gemini** (uma vez só): no repositório, vá em *Settings → Secrets and variables → Actions → New repository secret*. Nome: `GEMINI_API_KEY`. Valor: sua chave do Google AI Studio.
2. Envie o código para o branch `main`. O workflow **Build Jarvis APK** roda sozinho; também dá para rodar em *Actions → Build Jarvis APK → Run workflow*.
3. Quando terminar, baixe os artefatos da execução:
   - `Jarvis-Mobile-release-apk`: o rápido, para o dia a dia.
   - `Jarvis-Mobile-debug-apk`: reserva.
   Os artefatos ficam disponíveis por 14 dias.

Requisitos do build: Java 17, Gradle 8.9, `compileSdk` 35, `minSdk` 26 (Android 8.0). O workflow já configura tudo.

## Instalar e primeiro uso

1. Instale o APK. O release e o debug usam a mesma chave de assinatura (`jarvis-debug.keystore`), então um APK novo instala por cima do anterior e mantém suas memórias.
2. Abra o app e permita o **microfone**.
3. Diga "Jarvis" e faça uma pergunta.
4. **Notificações** (só para "ler notificações"): ligue o *Acesso às notificações* do Jarvis Mobile. Se o botão estiver cinza, vá em *Configurações → Apps → Jarvis Mobile → ⋮ → Permitir configurações restritas* e tente de novo.
5. **Localização** (só para "lugares perto"): o Android pede na primeira vez. Se negar, o Jarvis usa Caldas Brandão (PB).
6. **Obsidian** (opcional): diga "conectar Obsidian" e escolha a pasta do cofre.

## Permissões

| Permissão | Para quê |
|---|---|
| Microfone | ouvir você |
| Internet | Gemini e APIs públicas |
| Câmera | "abrir câmera", "ler QR code" e lanterna |
| Localização | "lugares perto" |
| Acesso às notificações | "ler notificações" (liberado por você nas configurações) |
| Calendário | espelhar a agenda do Jarvis no calendário do celular |
| Alarme (`SET_ALARM`) | timer, alarme e lembretes |
| Contatos | "ligar para..." e "mandar mensagem para..." |
| Não perturbe | modos foco, dormir e cinema (liberado por você nas configurações) |

## Estrutura

```
app/src/main/java/com/jarvis/mobile/
  MainActivity.kt        tela, estados, voz, roteamento dos comandos
  GeminiService.kt       chamadas ao Gemini (modelo reserva, texto, imagem, PDF, áudio)
  Personality.kt         personalidade e regras do Jarvis
  Api.kt                 rede com cache e timeout curto (base das APIs públicas)
  Popups.kt              pop-ups estilo janela
  Agenda.kt / AgendaStore.kt   janela e armazenamento da agenda
  Weather.kt             clima          Notifications.kt   notificações
  Morning.kt             modo bom dia   Obsidian.kt        cérebro (Obsidian)
  Holo.kt                núcleo holográfico, fundo e moldura das janelas
  Tools.kt               ferramentas do celular (timer, alarme, modos, contatos...)
  Semantic.kt            busca por semelhança na memória (TF-IDF + cosseno)
  Camera.kt / Qr.kt / Pix.kt   câmera, QR code e Pix
  FileReader.kt          leitura de arquivos
  Preview.kt / Music.kt  trechos de 30 s e consultas de música (iTunes)
  Gov.kt, Countries.kt, Books.kt, Translate.kt, TvMaze.kt, Anime.kt, AniList.kt,
  HackerNews.kt, Places.kt, Sports.kt, Formula1.kt, Wikipedia.kt, Imagens.kt
                         integrações com APIs públicas
  OlhoDeDeus.kt          mapa com aviões, terremotos, ISS e NASA
  Investigate.kt         modo investigue
  RoboCam.kt             pop-up do robô ao vivo (gatilhos do pedido + WebView com a página do robô)
  MemoryStore.kt         memória permanente
  Alexandria.kt          biblioteca de livros do celular
  CalendarSync.kt        espelha a agenda no calendário do celular
  ElevenVoice.kt         voz opcional do ElevenLabs (cai na voz do Android sem chave)
  ClapDetector.kt        duas palmas (desligado por padrão)
  DevMode.kt             painel do modo desenvolvedor
app/src/main/assets/robo/   site do robô (index.html, celular.js, cerebro.js, tv.js, vlog.js, visita.js); aberto no WebView com ?jarvis
docs/
  CHANGELOG.md           histórico de versões
  ESTADO_DO_PROJETO.md   estado atual e plano das próximas etapas
  PLANO_TECNICO.txt      resumo técnico
.github/workflows/main.yml   build do APK
```

## Ajustes rápidos

- Tratamento ("senhor"): `Personality.kt`, constante `ADDRESS`.
- Cidade do clima: `Weather.kt`, constantes `WEATHER_CITY`, `WEATHER_LAT` e `WEATHER_LON`.
- Duas palmas: `MainActivity.kt`, `CLAP_ENABLED` (hoje `false`).
- Modo desenvolvedor: diga "ativar modo desenvolvedor" para ver o painel com o registro do que o app faz.
- Para voltar ao dia a dia depois de um modo: diga "modo normal".

## Segurança e limites

- **A chave do Gemini fica dentro do APK.** Isso serve para uso pessoal, mas qualquer pessoa com o APK pode extraí-la. Mantenha o repositório **privado**, não compartilhe o APK e nunca coloque a chave no código: ela entra só pelo segredo `GEMINI_API_KEY` do GitHub.
- `jarvis-debug.keystore` é a chave de assinatura de depuração, versionada de propósito para que as atualizações instalem por cima. Não use essa chave para publicar na Play Store.
- A música do modo bom dia (`app/src/main/res/raw/back_in_black.mp3`) é material com direitos autorais. Se o repositório for tornado público, troque ou remova o arquivo.
- O Jarvis controla só o que o Android permite sem acessibilidade: abre apps e telas, liga a lanterna, ajusta volume, cria timers e alarmes e deixa ligações e mensagens prontas para você confirmar. Ele **não** lê a tela, não clica sozinho e não envia mensagens sozinho.
- A voz é a do Android (Text-to-Speech) e o reconhecimento usa o serviço de voz do aparelho; podem depender de internet e do que estiver instalado.
- O microfone só serve a uma coisa por vez, por isso as duas palmas ficam desligadas por padrão.

## Histórico

Veja [`docs/CHANGELOG.md`](docs/CHANGELOG.md).

## Licença

Projeto pessoal, sem licença definida (todos os direitos reservados).


## Central multimídia YouTube (nova integração)

- Comandos reconhecidos: "Jarvis, abrir YouTube", "Jarvis, pesquisar vídeos de [tema]",
  "Jarvis, tocar música de [artista/faixa]" e "Jarvis, procurar músicas de [tema]".
- Abre uma janela holográfica dentro da tela principal, com pesquisa do YouTube em WebView,
  botão de fechar e equalizador visual animado.
- A reprodução depende dos controles e das políticas do próprio YouTube; o WebView exige
  toque do usuário para iniciar mídia e não baixa nem redistribui conteúdo.
- Letras/sincronização de letras NÃO foram implementadas. O espaço de arquitetura fica
  reservado para uma etapa futura, separada do player e da pesquisa.
