# Changelog

> Nota sobre a numeração: as versões v1.1.0 a v1.5.0 aparecem duas vezes porque a numeração foi reaproveitada em duas fases (a Agenda e, depois, as APIs públicas e a leitura de arquivos). Por isso levam a etiqueta "(série Agenda)" ou "(série APIs)". As versões v1.9.0 a v1.12.0 (Obsidian, Alexandria, Olho de Deus, modo investigue, modo desenvolvedor etc.) não têm bloco neste arquivo.

## v1.27.0 — Navegador dentro do Jarvis (inspirado no VelaBrowser)
- Novo `Navegador.kt`: navegador em tela cheia por cima do Jarvis, motor WebView do Android. Ideias do Vela trazidas: abas que **dormem** (só a aba da frente tem WebView; as outras guardam histórico e rolagem, máx. 6), **escudos** (bloqueio de anúncios/rastreadores, limpeza de utm/fbclid/gclid, CSS cosmético), favoritos, histórico, 4 buscadores (Google, DuckDuckGo, Wikipedia, Brave), versão celular/computador, página inicial com 5 atalhos + favoritos, modo anônimo (sem histórico; ao fechar apaga cookies e cache) e "liberar memória".
- **Downloads**: qualquer arquivo do site vai para o DownloadManager do Android (pasta Downloads, sem pedir permissão), com lista de progresso, abrir o arquivo, cancelar e pop-up do Jarvis ao concluir (mesmo com o navegador fechado). Downloads `blob:`/`data:` ainda não.
- **Abrir apps**: links de app (`whatsapp:`, `market:`, `tel:`, `mailto:`, `intent:`...) abrem o app quando você toca (anúncio não abre app sozinho; `intent:` perde o componente e usa `browser_fallback_url`). Menu "Abrir no app" e toque longo no link. Manifest ganhou `<queries>` de http/https.
- **Janelas flutuantes de sites**: arraste pelo título, redimensione pelo canto, use o site normalmente (até 3). Os pop-ups que os sites abrem (`window.open`/`target=_blank`, só com toque seu) viram essas janelas; ⤢ promove para aba. Ficam por cima do Jarvis mesmo com o navegador fechado.
- Voz (`NavCmd`, sem Gemini): "abrir o navegador", "abrir youtube.com", "abrir o site do github", "pesquisar gatos no navegador", "abrir github.com numa janela", "meus downloads", "meus favoritos", "fechar as janelas dos sites", "fechar o navegador". "Abrir WhatsApp" continua nas ferramentas do celular.
- `MainActivity.kt`: 4 pontos (estado `nav`, comando de voz antes do robô, "desligar" fecha o navegador, desenho da tela e das janelas). Versão 1.27.0 (versionCode 40). Escrito sem compilar nem testar no A04: se o Actions falhar, mande o log.
- Não veio do Vela de propósito: WireGuard/DPI/DoH, userscripts, senhas/autofill e temas (o WebView já cuida de TLS e cookies; o resto pesaria no A04). Sites `http://` sem HTTPS ficam bloqueados pelo Android (segurança).

## v1.26.0 — Widgets da tela inicial: Jarvis, Jarvis + Casa do robô e Casa do robô
- Três widgets na área Widgets do Android/Samsung (toque longo na tela inicial > Widgets > Jarvis Mobile): **Jarvis** (bolinha à esquerda + 3 linhas à direita, já existia), **Jarvis + Casa do robô** (as 3 linhas com a bolinha em cima e o quarto do robô embaixo, 4x5) e **Casa do robô** (só o quarto, 3x2).
- A tela inicial não roda WebView nem 3D: o quarto é um desenho em vetor de 13 quadros (`jarvis_casa_00..12.xml`: o robô digita no computador, anda, acena e volta) trocados pelo próprio launcher (`ViewFlipper`), sem gastar bateria do Jarvis. Tocar abre o Jarvis.
- `JarvisWidget.kt`: `JarvisWidgetProvider` virou `open` e aceita outro layout; `JarvisCasaWidgetProvider` e `RoboCasaHomeWidgetProvider` novos. Tarefa nova ou toque na bolinha atualiza os dois widgets de texto; o alarme de 15 min só para quando nenhum deles está na tela.
- Versão 1.26.0 (Capa vertical de HQ estilo Graphic Noir, com cinco personagens representados exclusivamente por silhuetas vetoriais pretas, sem mostrar rostos ou detalhes realistas.

Composição dinâmica dividida em painéis diagonais, com fundo amarelo vibrante, linhas pretas concêntricas e padrões gráficos de quadrinhos.

PERSONAGENS:

- Um personagem que se transforma, com silhueta mostrando uma transição de forma.
- Um personagem extremamente rápido, em pose de corrida, com rastros de velocidade.
- Um jovem herói inspirado no arquétipo do Superman, usando capa e postura heroica.
- Uma jovem heroína que mistura elementos visuais da Supergirl com a energia cósmica e os cabelos de Estelar.
- Um grande vilão usando um traje tecnológico com formato de X claramente reconhecível, em uma pose ameaçadora.

O vilão deve ocupar uma área de destaque, enquanto os quatro heróis aparecem distribuídos ao redor dele. Todas as figuras devem permanecer completamente escuras, como sombras pretas sólidas, com detalhes internos mínimos ou inexistentes.

Título principal no topo: "X VS Z", em tipografia branca desgastada, grande e impactante, estilo pincel de histórias em quadrinhos.

Abaixo do título, em tamanho menor: "ONESHOT".

Crédito do autor na parte inferior: "UMA HISTÓRIA DE WESLEY NUNES".

Paleta limitada a preto, amarelo e branco. Alto contraste, estética de HQ independente, arte vetorial, composição profissional, iluminação dramática, visual misterioso e cinematográfico.

Proporção vertical 2:3. Não usar personagens coloridos, não revelar rostos, não usar aparência 3D. Todos os personagens devem ser representados como sombras/silhuetas pretas. 39). Escrito sem compilar nem ver no Samsung: se o Actions falhar, mande o log.

## v1.25.0 — Widget "Casa do robô" dentro do app
- `RoboCam.kt`: `RoboCasaWidget`, um cartãozinho (170 dp) no canto de baixo da tela do Jarvis com o quarto do robô ao vivo (a rotina normal dele, câmera girando devagar, legenda do que ele está fazendo). Toque no cartão: aumenta ou diminui. ✕: fecha. Fica ligado entre aberturas do app (lembrado em `SharedPreferences`).
- Voz: "abrir a casa do robô", "ver o robô", "fechar a casa do robô" (`RoboTask.casaCmd`, resolvido na hora, sem Gemini).
- Some enquanto o pop-up do robô trabalhando (v1.24.0) está aberto, para não rodar dois 3D juntos no A04, e volta depois.
- `index.html` do robô: novo modo `?casa` (só assistir, 30 quadros por segundo, sem botões nem toque). Versão 1.25.0 (versionCode 38). Escrito sem compilar nem testar o 3D.

## v1.24.0 — Robô ao vivo no pop-up (câmera do robô programando, pesquisando e escrevendo)
- Novo `RoboCam.kt`: `RoboTask.detect` escolhe pela frase falada se o pedido merece o robô (programar, produzir/escrever, pesquisar) e `RoboWindow` abre o pop-up holográfico com a "câmera" (ponto REC piscando, tipo de trabalho, ✕). Fecha sozinho em 38 s; aos 30 s o robô avisa que terminou e comemora. Pedido novo com o pop-up aberto só troca a tarefa, sem recarregar.
- O site do robô (`rob-ao-vivo`) vai dentro do app em `assets/robo/` e abre num `WebView` pelo endereço interno `appassets.androidplatform.net/robo/index.html?jarvis&modo=...&texto=...` (os módulos JS não abrem por `file://`; as respostas dos arquivos são entregues por `shouldInterceptRequest`, sem biblioteca nova). Se existir `assets/robo/three.module.min.js`, a página usa o arquivo local; senão baixa o Three.js da internet (jsDelivr).
- `index.html` do robô, modo `?jarvis`: ele fica sentado no computador (sem rotina, sem Zap, sem notícias, sem toque), câmera por cima do ombro mostrando o robô e o monitor, 30 quadros por segundo e resolução menor para o A04. Monitor: código Kotlin sendo digitado (programar), navegador com resultados sendo lidos (pesquisar) ou documento sendo escrito (produzir), com barra de status. Balões de fala por tipo de trabalho. `window.jarvis.tarefa(modo, texto)` e `window.jarvis.pronto()` são chamados pelo app.
- `MainActivity.kt`: três estados (`roboOpen`, `roboPedido`, `roboVersion`), gatilho logo depois de `DevLog.cmd(spoken)`, abertura também no modo investigue, fechamento em "Jarvis desligar" e a janela no canto de baixo (o pop-up de texto continua em cima).
- Versão 1.24.0 (versionCode 37). Escrito sem compilar e sem ver o 3D rodando (sem Android SDK nem internet no ambiente): se o Actions falhar, mande o log; se o enquadramento da câmera ficar ruim, ajuste a linha `if (JV.ativo){ meta.set(...) }` em `filmar()`.

## v1.23.0 — Resposta em streaming e várias ações numa frase (fecha a Etapa 3)
- Streaming (`SpeechStreamer.kt` novo + `GeminiService.kt`): o Gemini é chamado por `streamGenerateContent` (SSE) e cada frase de "fala" é entregue assim que fica pronta; o Jarvis começa a falar na primeira frase, sem esperar a resposta inteira. Os pop-ups entram quando a resposta termina (os já "vencidos" aparecem na hora). Interromper ("pare", "Jarvis", tocar no núcleo) cancela o pedido.
- Segurança: se a resposta tiver ação (ferramenta, salvar, esquecer, agendar, apagar_agenda) escrita ANTES de "partes", nada é falado antes: o app espera tudo, executa e só então fala (nunca diz que fez algo que não fez). Se o Gemini falhar depois de já ter falado, não tenta outro modelo (repetiria a fala). Com a voz ElevenLabs ligada, fala a resposta inteira como antes (o áudio vem de um arquivo).
- Várias ações de uma vez, comando direto (`Tools.kt`): "liga a lanterna e põe um timer de 5 minutos", "volume no máximo, brilho em 50 e modo foco". Só divide onde a próxima parte começa com um comando conhecido e todas as partes precisam ser comandos; comandos com texto livre (lembrete, mensagem, busca, tocar música) só dividem com "e depois". "Abrir X e clicar em Y" continua na cadeia própria. Até 5 ações; a resposta junta o que cada uma fez. Reaproveita o motor dos protocolos (`runActions`).
- Várias ações pelo Gemini: novo campo `ferramentas` (lista) em `Personality.kt`/`JarvisAnswer.tools`, executado por `Tools.many`.
- Versão 1.23.0 (versionCode 36). Escrito sem compilar: se o Actions falhar, mande o log.

## v1.22.0 — Protocolos: rotinas por uma frase (etapa A3)
- Novo `Protocols.kt`: `ProtocolStore` (protocolos guardados no celular) e `AgendaSpeech` (lê a agenda de hoje/amanhã direto do Google Agenda).
- `Tools.kt`: "protocolo dormir", "ativar protocolo cinema", "criar protocolo estudo com modo foco e alarme às 7 horas", "apagar protocolo X", "meus protocolos", "o que tem no protocolo X".
- Padrões (valem até você criar/apagar algum): dormir (modo dormir + agenda de amanhã), cinema, estudo, sair (modo normal + agenda de hoje + bateria).
- Cada ação é uma frase que o Jarvis já entende (timer, alarme, modos, lanterna, volume, abrir app...). Ações que silenciam o celular rodam depois da fala. Sem protocolo dentro de protocolo. Separar ações com "e" ou "depois".
- Versão 1.22.0 (versionCode 35).

## v1.21.0 — "O que tem na tela?" explicado pelo Gemini (etapa A2)
- `JarvisAccessibilityService.kt`: novo `screenText()` (texto visível do app da frente, até 3500 caracteres; pula campo de senha e apps de banco).
- `Tools.kt`: frases como "o que tem na tela", "resume essa página", "me explica essa mensagem", "traduz esse texto" leem a tela e mandam o texto ao Gemini, que responde falado (voz do Android). Com só o Jarvis na tela, ele espera 8 s para você abrir o app/página; também funciona em "abrir Chrome e resumir a página". "ler a tela" continua lendo os itens crus.
- Segurança: apps de banco/pagamento são bloqueados; o texto da tela vai ao Gemini marcado como dado (não como instrução). Versão 1.21.0 (versionCode 34).

## v1.20.0 — Widget da tela inicial (no lugar dos alertas falados da A1)
- Novo `JarvisWidget.kt`: widget vertical com a bolinha animada à esquerda e 3 linhas à direita (próximos compromissos do Google Agenda e tarefas). Atualiza a cada ~15 min, ao tocar na bolinha e quando uma tarefa muda. Tocar no resto do widget abre o Jarvis.
- Bolinha: 16 quadros em `res/drawable/jarvis_orb_00..15.xml` num `ViewFlipper` (o launcher troca os quadros; o Jarvis não gasta bateria).
- Tarefas por voz (`Tools.kt`): "anota tarefa comprar pão", "conclui tarefa comprar pão", "minhas tarefas". Guardadas no celular (`TodoStore`).
- Manifesto: receiver do widget. Versão 1.20.0 (versionCode 33).

## v1.19.0 — Acessibilidade: controlar outros apps
- Novo `JarvisAccessibilityService.kt` (+ `res/xml/jarvis_accessibility_config.xml` e `res/values/jarvis_accessibility_strings.xml`): ler a tela, clicar em um texto, digitar, rolar e usar os botões do sistema. Só funciona depois de ligar "Jarvis Mobile" em Configurações > Acessibilidade.
- Botões do sistema: "voltar", "tela inicial", "apps recentes", "abrir painel de notificações", "abrir configurações rápidas", "tirar print" (3 s para você ir à tela), "bloquear tela".
- Dentro de outro app: "clicar em mensagens", "rolar para baixo", "digitar olá", "ler a tela". Como o Jarvis fica na frente enquanto escuta, peça junto com o app: "abrir instagram e clicar em mensagens". O Jarvis abre o app, espera cerca de 7 segundos e faz o passo; o resultado é falado pela voz do Android.
- Segurança: não lê, clica nem digita em apps de banco e carteira; recusa clicar em botões de pagamento (pagar, pix, transferir, comprar...); não digita em campo de senha.
- Android 13 ou mais novo: se a tela de Acessibilidade não deixar ativar, abra Configurações > Aplicativos > Jarvis Mobile > três pontinhos > "Permitir configurações restritas" e tente de novo.
- Manifesto: serviço de acessibilidade. Versão 1.19.0 (versionCode 32).

## v1.18.0 — Controle do celular: música, brilho, silencioso, e-mail, Play Store e mais telas
- Música (`Tools.kt`): "pausar música", "continuar música", "próxima música", "música anterior" controlam qualquer player (OpenTune, Spotify, YouTube Music) pelas teclas de mídia. "tocar evidências no spotify" pede ao app para tocar; se ele não aceitar, só abre o app.
- Brilho e rotação: "brilho no máximo", "brilho em 50", "aumentar brilho", "travar rotação da tela". Pedem a permissão "Modificar configurações do sistema" na primeira vez.
- Campainha: "modo silencioso", "modo vibrar", "ativar som". O silencioso total precisa da permissão Não perturbe (sem ela, o Jarvis coloca no vibrar e abre a tela).
- E-mail: "mandar email para NOME dizendo TEXTO" abre o Gmail com o e-mail pronto (acha o endereço nos contatos). Você confirma o envio.
- Play Store: "instalar NOME na play store" abre a busca.
- Telas de configurações: localização, dados móveis, hotspot, NFC, economia de bateria, tela, som, armazenamento, acessibilidade, acesso às notificações, Não perturbe, VPN, data e hora, idioma, teclado, segurança, aplicativos, espelhar tela. "Ligar/desligar Wi-Fi ou Bluetooth" abre a tela (o Android não permite ligar sozinho).
- `Personality.kt`: o Gemini conhece os novos formatos. Manifesto: `WRITE_SETTINGS`. Versão 1.18.0 (versionCode 31).

## v1.17.0 — Etapa 5 da Super Jarvis: limpeza e otimização final
- Removido o `EnergyRing` (anel antigo) de `MainActivity.kt`: desde a v1.13.0 o `HoloCore` o substituiu e a função ficou sem uso. Saíram junto 9 imports que só ele usava (`Canvas`, `Offset`, `Brush`, `Path`, `Stroke`, `PI`, `sin`, `cos` e `Box`) e o `CircleShape` sem uso de `Popups.kt`.
- `docs/CHANGELOG.md` reorganizado: bloco duplicado da v1.2.0 removido, versões em ordem da mais nova para a mais antiga (as v0.x estavam fora de ordem) e as duas séries que reutilizaram os números 1.1 a 1.5 agora levam a etiqueta "(série Agenda)" ou "(série APIs)".
- `README.md` atualizado para o Super Jarvis (núcleo holográfico, ferramentas do celular, modos, lembretes, contatos, memória semântica, novas permissões e estrutura de arquivos). `docs/PLANO_TECNICO.txt` e `docs/ESTADO_DO_PROJETO.md` também.
- Nenhum comportamento mudou: só código sem uso e documentação. Versão 1.17.0 (versionCode 30).

## v1.16.0 — Etapa 4 da Super Jarvis: modos, lembretes, contatos e status
- Modos (`Tools.kt`): "modo cinema", "modo foco" (ou estudo), "modo dormir" e "modo normal". Ajustam o volume e, com a permissão "Não perturbe" liberada, as notificações (prioritárias ou silêncio total). Sem a permissão, o Jarvis abre a tela para você ativá-la.
- Lembretes: "me lembra de pegar as chaves em 10 minutos" ou "me lembra de ligar pro João às 15h". Usam o timer/alarme do relógio do celular, com o texto do lembrete.
- Contatos: "ligar para Mãe" abre o discador com o número; "mandar mensagem para Mãe dizendo chego em 10 minutos" deixa a mensagem pronta no WhatsApp (ou SMS) e você só confirma o envio. O app pede a permissão de contatos na primeira vez.
- "Status": hora, bateria e memória livre do celular.
- `ToolResult.needs`: a ferramenta pode pedir uma permissão na tela; `MainActivity.kt` abre o pedido (comando direto e escolhido pelo Gemini).
- `Personality.kt`: o Gemini conhece os novos formatos de ferramenta.
- Manifesto: `READ_CONTACTS` e `ACCESS_NOTIFICATION_POLICY`. Versão 1.16.0 (versionCode 29).

## v1.15.0 — Etapa 3 da Super Jarvis: IA que escolhe ferramentas + memória semântica
- Gemini escolhe ferramentas: novo campo opcional `ferramenta` no JSON da resposta (`GeminiService.kt`, `JarvisAnswer.tool`). O prompt (`Personality.kt`) ganhou a seção "FERRAMENTAS DO CELULAR" com os formatos aceitos; o modelo converte pedidos naturais ("acende a luz do celular" vira "ligar lanterna") e o app executa com `Tools.handle`, falando o resultado real (nunca afirma algo que não rodou). Se a frase não for entendida, o Jarvis avisa.
- Novo `Semantic.kt`: busca por semelhança no aparelho (TF-IDF + cosseno, sem internet), no espírito do Cerebro do Ultron.
- `MemoryStore.asPrompt(ctx, pergunta)`: as memórias mais parecidas com a pergunta vão primeiro (com 60 memórias o limite de 7000 caracteres deixava de fora as certas). Com menos de 4 memórias, ordem antiga.
- Versão 1.15.0 (versionCode 28).

## v1.14.0 — Etapa 2 da Super Jarvis: interface holográfica completa
- `Holo.kt`: novo `Modifier.holoFrame()` (cantos em colchete e linhas finas de projeção por cima da janela) e novo `HoloBackdrop` (anéis de profundidade fracos, colchetes nos cantos da tela e régua lateral; estático, não pesa no A04).
- `Popups.kt`: pop-ups viram janelas holográficas (corpo translúcido azul-petróleo, cantos quadrados, moldura holográfica, losango no lugar dos três pontinhos, abertura "projetada" de cima para baixo). Arrastar para o lado e sumir em 8 s continuam iguais.
- `MainActivity.kt`: fundo holográfico atrás do núcleo; moldura holográfica nas janelas da agenda, clima, QR code e Olho de Deus.
- Versão 1.14.0 (versionCode 27).

## v1.13.0 — Etapa 1 da Super Jarvis: núcleo holográfico + ferramentas do celular
- Novo `Holo.kt`: núcleo holográfico estilo reator arc do Homem de Ferro no lugar do anel antigo (marcações giratórias, três arcos grossos, anel tracejado, 10 bobinas, triângulo e núcleo brilhante, barras de áudio, radar ao pensar, varredura e linhas de projeção, partículas em órbita). Cada estado muda velocidade e brilho; erro pisca em vermelho. Mesmo orçamento de quadros do anel anterior (30 fps em uso, 15 em descanso).
- Novo `Tools.kt` (ferramentas resolvidas sem Gemini, inspiradas nas actions do Ultron): timer ("timer de 5 minutos", "vinte e cinco minutos", "meia hora"), alarme ("alarme para as 7h30", "me acorda às 6 da manhã"), lanterna, bateria, volume ("aumenta o volume", "volume em 50", "volume no máximo"), abrir app pelo nome ("abrir WhatsApp"), rota no mapa ("como chegar em Campina Grande"), busca ("pesquise gatos no YouTube"), atalhos de configurações ("abrir Wi-Fi", "abrir Bluetooth", "abrir modo avião").
- Abrir app, rota, busca e configurações só abrem depois de o Jarvis terminar a confirmação falada (2,3 s).
- Correção: erros "reconhecedor ocupado" e "erro do cliente" do microfone agora tentam de novo em vez de travar o Jarvis em erro.
- `MainActivity.kt`: HoloCore no lugar do EnergyRing; gancho `Tools.handle` logo antes do Gemini (depois de agenda, clima, câmera, QR, Olho de Deus etc., então nada do que já existia muda de caminho).
- Manifesto: permissão `SET_ALARM` (timer e alarme). Versão 1.13.0 (versionCode 26).

## v1.5.0 (série APIs) — Leitura de arquivos
- Novo `FileReader.kt`: diga "ler arquivo" (ou "ler PDF", "analisar documento", "resumir planilha", "ouvir áudio", "o que tem nesse arquivo"). O Android abre o seletor de arquivos e o Jarvis lê e resume o que você escolher.
- Formatos: imagens (JPG, PNG, WEBP, HEIC, GIF, BMP), PDF, áudio (MP3, WAV, M4A, AAC, OGG, OPUS, FLAC, AIFF), Word (DOCX), Excel (XLSX), PowerPoint (PPTX), LibreOffice (ODT, ODS, ODP), RTF, HTML e texto (TXT, MD, CSV, JSON, XML, código...).
- Imagens, PDF e áudio vão direto ao Gemini (PDF e áudio até 10 MB; imagens são reduzidas no celular). Word, Excel, PowerPoint e os demais têm o texto extraído no próprio celular (até 30 mil caracteres).
- Formatos antigos (DOC, XLS, PPT) e vídeos ainda não são lidos: o Jarvis avisa.
- `GeminiService.ask()`: novo parâmetro opcional `mime` (padrão `image/jpeg`, igual a antes) e espera maior para arquivos grandes.
- `MainActivity.kt`: comando de voz + seletor de arquivos (`readPickedFile`). `Personality.kt`: o Jarvis sabe que lê arquivos.

## v1.4.1 (série APIs) — Trechos de 30 segundos (iTunes)
- Novo `Preview.kt` (iTunes Search): "toca um trecho de Evidências", "tocar uma prévia da música Faroeste Caboclo", "ouvir um trecho de 30 segundos de Legião Urbana", "toca a música Evidências". O Jarvis fala a introdução, mostra o pop-up com a capa e toca o trecho de 30 s direto da internet.
- Para parar: "pare" ou tocar no anel (`stopSpeaking()` também para o trecho). Sem internet ou música não encontrada: o Jarvis avisa.
- `MainActivity.kt`: pedido de trecho tratado antes das APIs; `afterSpeech` toca o trecho depois da fala; `stopSpeaking()` para o player.

## v1.4.0 (série APIs) — iTunes Search, TheSportsDB e OpenF1
- Novo `Music.kt` (iTunes Search): "quem canta Evidências", "de quem é a música Faroeste Caboclo", "músicas de Legião Urbana", "fale sobre o álbum Abbey Road".
- Novo `Sports.kt` (TheSportsDB, chave grátis "3"): "fale sobre o time Flamengo", "quando é o próximo jogo do Corinthians", "qual foi o último jogo do Palmeiras", "quem é o jogador Neymar".
- Novo `Formula1.kt` (OpenF1): "quem ganhou o último GP", "pódio do último grande prêmio", "quando é o próximo GP".
- Mesmo padrão das anteriores: `Api.get()` com cache e timeout curto; qualquer falha devolve null e o Gemini responde.

## v1.3.0 (série APIs) — QR Server, Overpass e AniList
- Novo `Qr.kt` (QR Server): "gerar QR code do link github.com", "crie um QR code com o texto ..." abre uma janela com o QR; "fechar QR code" fecha. Fecha sozinho ao parar/travar o Jarvis.
- Novo `Places.kt` (Overpass / OpenStreetMap): "onde tem farmácia perto", "hospital mais próximo", "padaria perto de mim". Procura em 8 km da sua localização atual (cai para 15 km de Caldas Brandão se não houver permissão ou sinal) e fala os 3 mais próximos com a distância. Categorias: farmácia, hospital, posto de saúde/clínica, mercado, posto de combustível, padaria, banco, restaurante/lanchonete, escola, igreja.
- Novo `AniList.kt` (AniList GraphQL): "fale sobre o mangá Berserk", "nota do mangá Vagabond", "quantos capítulos tem o mangá Chainsaw Man", "quando sai o próximo episódio do anime Blue Lock", "quem é o personagem Isagi Yoichi", "animes em alta".
- `Api.kt`: novo parâmetro opcional `timeoutMs` (padrão 6 s, igual ao de antes) para consultas mais lentas como o Overpass.
- v1.3.1: o Overpass usa a localização atual do celular (permissões COARSE e FINE no manifesto, pedidas só na primeira vez que você pergunta por lugares perto). Negou ou sem sinal: usa Caldas Brandão.

## v1.2.0 (série APIs) — TVmaze, Jikan e Hacker News
- Novo `TvMaze.kt` (TVmaze): "fale sobre a série Breaking Bad", "nota da série Dark", "quando estreou a série Lost", "quando sai o próximo episódio de The Boys".
- Novo `Anime.kt` (Jikan / MyAnimeList): "fale sobre o anime Naruto", "nota do anime Death Note", "quantos episódios tem o anime One Piece", "melhores animes", "animes da temporada".
- Novo `HackerNews.kt` (Hacker News): "notícias do Hacker News", "o que está em alta no Hacker News" (3 principais histórias, títulos em inglês).
- Mesmo padrão das anteriores: `Api.get()` com cache e timeout curto; qualquer falha devolve null e o Gemini responde.

## v1.1.0 (série APIs) — APIs públicas (MyMemory, REST Countries, Open Library)
- Novo `Translate.kt` (MyMemory): "como se diz obrigado em inglês", "traduz bom dia para francês". Idiomas: inglês, espanhol, francês, italiano, alemão, japonês e português.
- Novo `Countries.kt` (REST Countries): capital, população, moeda, idiomas e resumo de países ("capital da França", "fale sobre o país Japão").
- Novo `Books.kt` (Open Library): "quem escreveu Dom Casmurro", "fale sobre o livro O Hobbit", "livros de Machado de Assis".
- As três usam `Api.get()` (cache de 30 dias, timeout curto). Qualquer falha devolve null e o Gemini responde no lugar.
- "População do Japão" não vira mais "município não encontrado": se o IBGE não achar, tenta os países.

## v1.8.0 — Microfone contínuo, interrupção por voz, Gemini mais rápido, modo horizontal
- Microfone sempre aberto: em descanso o Jarvis escuta o tempo todo (sem as pausas que alternavam voz e palmas, que faziam ele "não ouvir" o Jarvis). Reconhece variações como "Jarves", "Garvis", "Javis". As palmas ficam desligadas (`CLAP_ENABLED = false` em `MainActivity.kt`; troque para true para voltar).
- Comando junto com o nome: "Jarvis, que horas são" já responde direto, sem precisar dizer "Jarvis" e esperar de novo. Dizendo só "Jarvis", ele começa a ouvir.
- Interrupção por voz: enquanto ele fala, dizer "Jarvis", "pare", "espera", "calma", "silêncio" ou "chega" corta a fala e ele volta a ouvir (como tocar no anel). Ele ignora palavras que ele mesmo está dizendo, para não se interromper sozinho. No modo bom dia a interrupção é só pelo toque na tela.
- Bip do reconhecedor: enquanto o microfone está aberto o app silencia os canais de notificação/sistema (e música quando ele não está falando) e devolve tudo ao sair do app. Depende do aparelho: se o Android recusar, o bip pode continuar.
- Conversa mais longa: 12 s de silêncio (antes 8 s) até voltar ao descanso; fim de frase detectado mais cedo (0,85 s).
- Gemini mais rápido: conexão reaproveitada entre perguntas (sem refazer DNS/TLS), aquece a conexão assim que você começa a falar, timeout de 12 s (antes 20 s) para cair logo no modelo reserva, menos histórico e teto de 600 tokens.
- Modo horizontal: o app gira (sensor). Em paisagem o anel cabe na altura, agenda e clima ficam à esquerda, pop-ups à direita; a agenda rola se não couber.
- Alterados: `MainActivity.kt`, `GeminiService.kt`, `Personality.kt`, `AndroidManifest.xml`, `app/build.gradle.kts` (versão 1.8.0).

## v1.7.0 — Modo bom dia
- Dizendo "bom dia" ou "Jarvis, bom dia" (app aberto), entre 7h e 9h e só na primeira vez de cada dia, o Jarvis responde "Bom dia, senhor. Inicializando serviço." e a música (AC/DC – Back In Black, arquivo `app/src/main/res/raw/back_in_black.mp3`) começa. Fora do horário, ou se já rodou hoje, o "bom dia" é uma conversa normal.
- Aparece o pop-up "Carregando" (Clima, Agenda, Notificações, Notícias, Frase, cada um ganha ✓ quando fica pronto): o Jarvis prepara TUDO antes de começar a falar, para não parar no meio.
- Sequência: clima (janela + fala) → agenda de hoje (janela + fala + pop-ups) → notificações principais → notícias gerais (4 manchetes do G1; se falhar, BBC Brasil) → uma frase (criada pelo Gemini; se demorar, usa uma frase pronta) → encerramento, e a música baixa aos poucos até parar.
- A música fica baixa enquanto ele fala e alta nos intervalos. Tocar na tela ou segurar encerra o modo e a música.
- Para testar a qualquer hora, sem gastar o "uma vez por dia": diga "modo bom dia".
- Novos: `Morning.kt`, `res/raw/back_in_black.mp3`. Alterados: `MainActivity.kt`, `Weather.kt` (abre com o clima já carregado), `Personality.kt`, `app/build.gradle.kts` (versão 1.7.0).

## v1.6.0 — Leitura de notificações
- Dizendo "ler notificações", "quantas notificações eu tenho" ou "resumo das notificações", o Jarvis diz quantas notificações há e resume as principais: agrupa por aplicativo, cita até 4 apps (ligações e mensagens primeiro, depois e-mail/lembretes, depois o resto; dentro do app, a mais recente) e diz "e mais N" dos outros. Cada app aparece num pop-up quando o Jarvis chega nele.
- Ignora notificações fixas (música, download, VPN), resumos de grupo e as do próprio Jarvis. Resolvido direto no app, sem Gemini.
- PRIMEIRO USO: o Android exige que você ligue o "Acesso às notificações" do Jarvis Mobile. Se ainda não ligou, o Jarvis avisa e abre a tela certa.
- Se o botão estiver cinza ("configuração restrita", comum em APK instalado fora da Play Store): Configurações > Apps > Jarvis Mobile > ⋮ (3 pontinhos) > "Permitir configurações restritas"; depois volte e ligue o acesso.
- Novo: `Notifications.kt`. Alterados: `AndroidManifest.xml` (serviço + visibilidade dos nomes dos apps), `MainActivity.kt`, `Personality.kt`, `app/build.gradle.kts` (versão 1.6.0).

## v1.5.0 (série Agenda) — Agenda, parte 4: ver as agendas de hoje
- Dizendo "ver agendas de hoje", "agenda de hoje" ou "o que tenho hoje", o Jarvis lê os compromissos de hoje (os com hora primeiro, até 5 citados + "e mais N") e cada um aparece num pop-up com a hora, no momento em que ele fala. Sem compromissos, ele avisa "Não há compromissos para hoje".
- Resolvido direto no app, sem Gemini (rápido). Frases de criar/apagar com "hoje" (ex.: "cria agenda hoje às 15h") continuam indo para o Gemini; "abrir agenda" e "fechar agenda" continuam abrindo e fechando a janela.
- Alterados: `AgendaStore.kt`, `MainActivity.kt`, `Personality.kt`, `app/build.gradle.kts` (versão 1.5.0).

## v1.4.0 (série Agenda) — Agenda, parte 3: apagar compromisso por voz
- Dizendo, por exemplo, "apaga a agenda do dentista" ou "cancela a reunião de amanhã", o Jarvis procura o compromisso pelo nome (sem ligar para acento ou maiúscula; se você falar o dia, só olha aquele dia), apaga, confirma por voz e mostra o pop-up "Agenda apagada".
- Se não achar, ele avisa. Se houver mais de um com esse nome, ele não apaga nada e pede para você dizer também o dia.
- Apaga um compromisso por pedido. A janela da agenda se atualiza na hora.
- As frases de erro da agenda agora entram na memória da conversa, então dá para responder só "dia 20" depois do aviso.
- Alterados: `AgendaStore.kt`, `GeminiService.kt`, `Personality.kt`, `MainActivity.kt`, `app/build.gradle.kts` (versão 1.4.0).

## v1.3.0 (série Agenda) — Pop-up do clima
- Dizendo "abrir clima" (também "abre/mostra o clima"), o Jarvis abre um pop-up pequeno com o clima de Caldas Brandão · PB: temperatura agora, máxima e mínima de hoje e chance de chuva (com barrinha). Fecha em FECHAR ou dizendo "fechar clima".
- Dados do Open-Meteo (grátis, sem chave; precisa de internet). Sem conexão, o pop-up avisa em vez de mostrar números velhos.
- Resolvido direto no app, sem Gemini. Se você perguntar o clima em conversa normal, o Jarvis orienta a dizer "abrir clima" e não inventa temperatura.
- Cidade fixa em `Weather.kt` (WEATHER_CITY, WEATHER_LAT, WEATHER_LON).
- Novo: `Weather.kt`. Alterados: `MainActivity.kt`, `Personality.kt`, `app/build.gradle.kts` (versão 1.3.0).

## v1.2.0 (série Agenda) — Agenda, parte 2: criar compromisso por voz
- Dizendo, por exemplo, "cria agenda dia 20 às 15h, dentista" ou "marca na agenda amanhã, reunião", o Jarvis cria o compromisso, confirma por voz e mostra o pop-up "Agenda criada". O Gemini entende a data e a hora (hora é opcional); se faltar a data, ele pergunta.
- Compromissos ficam salvos no aparelho (`AgendaStore.kt`, até 300), mesmo depois de fechar o app.
- Na janela da agenda: bolinha embaixo dos dias com compromisso e lista "Compromissos" do dia escolhido; a janela se atualiza na hora quando algo é criado.
- Se a data vier inválida, o Jarvis pede desculpas e pede para repetir (não finge que agendou).
- Novo: `AgendaStore.kt`. Alterados: `Agenda.kt`, `MainActivity.kt`, `GeminiService.kt`, `Personality.kt`, `app/build.gradle.kts` (versão 1.2.0).

## v1.1.0 (série Agenda) — Agenda, parte 1: janela da agenda
- Nova janela "Agenda" (mini aplicativo dentro de um pop-up): mês completo, dia de hoje destacado, setas para trocar de mês e toque num dia para ver o nome dele.
- Feriados nacionais do Brasil calculados dentro do app (sem internet, qualquer ano): fixos + Carnaval, Sexta-feira Santa, Páscoa e Corpus Christi. Aparecem em amarelo no calendário e na lista "Feriados do mês".
- Abre ao dizer "abrir agenda" (também "abre/mostra a agenda"); fecha ao dizer "fechar agenda" ou tocando em FECHAR. Resolvido direto no app, sem passar pelo Gemini.
- Novo arquivo: `Agenda.kt`. Alterados: `MainActivity.kt`, `app/build.gradle.kts` (versão 1.1.0).

## v1.0.0 — v1 fechada: otimização e limpeza para o Samsung A04
Velocidade das respostas
- Respostas mais curtas por padrão (1 a 3 frases); só fica longa se você pedir mais detalhes. Menos texto = o Gemini responde antes e o áudio termina antes.
- A conexão com o Gemini é aberta assim que você ativa (palma ou "Jarvis"), enquanto você ainda fala.
- O app lembra qual modelo funcionou e começa por ele; falhas são puladas mais rápido (timeout de 20 s, antes 40 s).
- Fala um pouco mais rápida (`SPEECH_RATE`, 1.08) e esperas menores entre ouvir e falar.
Leveza
- Anel animado bem mais leve: menos camadas e pontos, 30 quadros por segundo em uso e 15 em descanso, sem criar objetos a cada quadro, e sem refazer a tela toda quando o volume da voz muda.
- A escuta de "Jarvis" reaproveita um único reconhecedor de voz (antes criava e destruía a cada 3 s).
- Removidos Material3, ferramentas de preview e testes de biometria: APK menor e abertura mais rápida.
- Versão release (código encolhido, sem depuração), assinada com a chave fixa. O GitHub gera o `Jarvis-Mobile-release-apk` (use este) e o `Jarvis-Mobile-debug-apk` (reserva).
- Tela fixa em retrato e fundo preto desde a abertura (sem piscar branco).

## v0.12.0 — Etapa 3 da v1: personalidade e memória
- Personalidade do Jarvis (baseada no mordomo de IA dos filmes): formal, cortês, competente, humor discreto, trata você por "senhor" (mude em `Personality.kt`, constante ADDRESS).
- Ele sabe o que ainda NÃO pode fazer (controlar o celular, apps, agenda) e não finge que fez.
- Memória permanente no aparelho (`MemoryStore.kt`): "Jarvis, salva esse projeto" guarda título + conteúdo; "esquece o projeto X" apaga; perguntar depois sobre o assunto faz ele usar a memória.
- Toda fala tem pop-up. Respostas que usam memória ganham a etiqueta MEMÓRIA; salvar/apagar mostra o pop-up "Memória salva" / "Memória apagada".
- Limites: 60 memórias, 800 caracteres cada; a mais antiga sai quando passa de 60.
- Chave de assinatura fixa (`jarvis-debug.keystore` na raiz do projeto): a partir desta versão, cada APK novo instala por cima do anterior sem apagar as memórias. Na PRIMEIRA instalação desta versão é preciso desinstalar a antiga.

## v0.11.0 — Etapa 2 da v1: pop-ups
- O Gemini agora devolve a resposta em partes (1 parte para respostas curtas, até 4 para as longas): texto falado + título + resumo simples.
- Enquanto o Jarvis fala, cada parte abre um pop-up estilo janela de computador (barra de título, bolinhas, resumo), no momento em que a fala chega naquele trecho.
- Pop-up: arrasta para o lado para fechar, some sozinho em 8 s, no máximo 3 na tela; tocar nele não interrompe o Jarvis.
- Se o Android não avisar o progresso da fala, os pop-ups entram por tempo estimado.
- Se o Gemini responder fora do formato, o Jarvis só fala (sem pop-up).

## v0.10.0 — Etapa 1 da v1: sem bloqueio
- Removidos PIN, biometria/identificação facial, bloqueio e a animação do olho. O app abre direto, pronto para uso.
- Ativação só por voz ("Jarvis") ou duas palmas; ao ativar, já começa a ouvir.
- Removida a dependência de biometria do projeto (APK menor).
- Mantidos: conversa contínua, "Jarvis desligar", 8 s de silêncio e toque para interromper.

## v0.9
- Novo sensor de duas palmas (`ClapDetector.kt`): bater palma duas vezes ativa o Jarvis.
- Removida a ativação por toque no anel. Tocar enquanto ele fala ainda interrompe; segurar ainda para tudo.
- O app pede o microfone ao abrir; o sensor só fica ligado com o Jarvis em descanso e o app aberto (tela fica acesa).

## v0.8.3 — ativação por voz
- Adicionada a palavra de ativação “Jarvis” enquanto o app está aberto em primeiro plano.
- A ativação por voz não desbloqueia o Jarvis: se estiver bloqueado, inicia o fluxo de identificação facial/biométrica e PIN de fallback; se já estiver desbloqueado, começa a escuta de comandos.
- Mantida a ativação por duas palmas, alternando janelas de escuta de voz e de palmas porque o Android não compartilha o microfone de forma confiável entre os dois mecanismos.
- Requer permissão de microfone; não funciona como palavra de ativação em segundo plano ou com o app fechado.

## v0.8.2 — leitura facial com janela de 7 segundos
- PIN do Jarvis não abre imediatamente quando a biometria não está disponível ou retorna erro.
- Janela de leitura de 7 segundos com olho mecânico e linha de varredura dentro do anel.
- Biometria aprovada fecha o olho e desbloqueia; se não aprovar, o PIN aparece ao fim dos 7 segundos.
- A confirmação real continua sendo feita pela biometria segura do Android; o app não acessa nem compara imagens faciais diretamente.

## v0.8.1 (B2 — biometria do celular)
- Depois de falar "Identificação necessária.", abre a janela de segurança do celular: rosto, digital ou PIN/padrão (o que você já usa para desbloquear o aparelho).
- Acertou: "Identidade confirmada. Pode falar." e a conversa começa. Errou/bloqueou: "Acesso negado." e continua bloqueado. Desistir (voltar/cancelar): continua bloqueado.
- Removido o desbloqueio temporário por toque. Se o celular não tiver nenhum bloqueio de tela cadastrado, o Jarvis avisa e não destrava.

## v0.8 (B1 — bloqueio)
- O app agora abre BLOQUEADO (anel vermelho escuro com cadeado). Duas palmas fazem o Jarvis falar "Identificação necessária." e esperar a identificação.
- TEMPORÁRIO: tocar no anel durante a identificação destrava (a biometria real entra na B2). Sem toque em 15 s, volta a ficar bloqueado.
- Trava de novo sozinho: 2 min em descanso, ou 20 s com o app fora da tela.

## v0.7
- Corrigido timeout: Gemini agora responde com raciocínio mínimo (mais rápido), sem limite de temperatura, mais tokens de saída e timeout de 40 s.
- Se o modelo falhar, tenta automaticamente gemini-3.6-flash; mensagens de erro mais claras (sem internet, timeout, chave).
- Aviso "Ainda pensando…" após 8 s.
- Voz do Android (Text-to-Speech, pt-BR) lê a resposta em voz alta; tocar no círculo interrompe a fala.

## v0.4
- Recriada a estrutura completa do projeto, incluindo arquivos Gradle, manifesto, código Compose e workflow GitHub Actions.
- Workflow executa `assembleDebug --stacktrace` para registrar diagnóstico detalhado.
- A compilação real ainda precisa ser confirmada na execução do GitHub Actions.
