// VISITA: entrar no quarto em primeira pessoa, conversar ao vivo, pedir coisas e escrever no livro de visitas.
// Tudo que o robô faz aqui é feito de verdade: pesquisa no computador, escreve na mesinha, vê TV no sofá.
// Cole aqui o endereço do Worker de servidor-visita.js (ex: https://visita.seunome.workers.dev). Vazio = respostas locais e dados só neste aparelho.
const VAPI = 'https://visita.gracanunes848.workers.dev';
let remotas = null;
if (VAPI) fetch(VAPI + '/visitas').then(r => r.json()).then(j => { if (Array.isArray(j)) remotas = j.map(x => ({...x, gostou:!!x.gostou})); }).catch(() => {});
const envia = (rota, corpo) => { if (VAPI) fetch(VAPI + rota, {method:'POST', headers:{'Content-Type':'application/json'}, body:JSON.stringify(corpo)}).catch(() => {}); };
const POS = /gost|ador|amei|lind|leg[aá]l|legal|top|fofo|incr[ií]vel|bonit|parab|obrigad|massa|show|maravilh|perfeit|❤|🥰|😍|saudade|amig/i;
const RUIM = /idiot|burr[oa]|feio|feia|chato|chata|odeio|lixo|merda|porra|caralho|imbecil|ot[aá]ri|cala a boca/i;
const rnd = a => a[Math.floor(Math.random()*a.length)];
const clamp = (v,a,b) => Math.max(a, Math.min(b, v));
const lerLS = (k, def) => { try { return JSON.parse(localStorage.getItem(k) || 'null') ?? def; } catch { return def; } };
const gravaLS = (k, v) => { try { localStorage.setItem(k, JSON.stringify(v)); } catch {} };
const hm = ms => new Date(ms).toLocaleDateString('pt-BR') + ' ' + new Date(ms).toLocaleTimeString('pt-BR', {hour:'2-digit', minute:'2-digit'});

export function paginaVisitas(){   // o que ele guardou das visitas (neste aparelho)
  const v = remotas || lerLS('visitasRobo', []);
  if (!v.length) return 'Ainda ninguém veio me visitar. A porta fica no canto do fundo.';
  return v.slice(-8).reverse().map(x => hm(x.em) + ' — ' + x.nome + ': ' + (x.gostou ? 'GOSTEI da visita! ' : 'visita rápida. ') +
    'Conversamos ' + x.msgs + ' vez(es), ' + x.min + ' min.' + (x.livro ? ' Ele(a) escreveu no meu livro: “' + x.livro + '”' : '')).join('\n');
}

export function criar(C){
  const {THREE, cena, camera, renderer, robo, paredes, LOCAIS, girar, estado, sentir, CARA, FRASES, lerWiki, frases, recorte, IMPROPRIO} = C;
  const VEL = 1.2;
  const S = {on:false, mix:false, fase:'', rv:{x:0,z:0,yaw:0}, passo:0, anda:0, pose:0, tipoCur:'visita', t:0, dorme:false,
    vp:{x:2.85, z:-2.5, yaw:-.8, pitch:0}, ini:0, pontos:0, msgs:0, nome:'', fala:'', falaAte:0, tarefa:null, chegouT:0, livro:'',
    expulso:false, antes:'', caixas:[], andou:0, auto:null};

  /* ---------- a porta (parede do fundo) e o livro de visitas (mesinha) ---------- */
  const mt = (c,r=.6) => new THREE.MeshStandardMaterial({color:c, roughness:r});
  const porta = new THREE.Group(); porta.userData.toque = 'visitar'; paredes[0].add(porta);
  const caixa = (w,h,d,m,x,y,z,pai=porta) => { const o = new THREE.Mesh(new THREE.BoxGeometry(w,h,d), m); o.position.set(x,y,z); pai.add(o); return o; };
  caixa(1.0,2.05,.05,mt(0x3a2a20),2.85,1.03,-3.47);
  caixa(.86,1.92,.06,mt(0x8a5a38),2.85,.97,-3.45);
  caixa(.06,.06,.08,mt(0xffd23f,.3),3.14,.95,-3.40);
  const cv = document.createElement('canvas'); cv.width = 256; cv.height = 80; const g = cv.getContext('2d');
  g.fillStyle = '#1f8f6a'; g.fillRect(0,0,256,80); g.fillStyle = '#fff'; g.font = 'bold 44px system-ui'; g.textAlign = 'center'; g.textBaseline = 'middle'; g.fillText('🚪 VISITAR', 128, 42);
  const tx = new THREE.CanvasTexture(cv); tx.colorSpace = THREE.SRGBColorSpace;
  const placa = new THREE.Mesh(new THREE.PlaneGeometry(.64,.2), new THREE.MeshBasicMaterial({map:tx, toneMapped:false})); placa.position.set(2.85,2.18,-3.43); porta.add(placa);
  const livro3d = new THREE.Group(); cena.add(livro3d);
  caixa(.22,.05,.3,mt(0xb0303c),.75,.865,3.08,livro3d); caixa(.2,.01,.28,mt(0xfff6dc),.75,.895,3.08,livro3d);

  /* ---------- interface ---------- */
  const st = document.createElement('style');
  st.textContent = `#vis{position:fixed;inset:0;z-index:7;touch-action:none;user-select:none;-webkit-user-select:none}
  #vis button,#visIni button{border:0;border-radius:12px;padding:11px 14px;background:#1f8f6a;color:#fff;font:700 15px system-ui}
  #visSair{position:absolute;left:12px;top:calc(12px + env(safe-area-inset-top));background:#000a!important}
  #visLivro{position:absolute;right:12px;top:calc(12px + env(safe-area-inset-top));background:#8a2f3b!important}
  #visFala{position:absolute;left:10px;right:10px;bottom:calc(10px + env(safe-area-inset-bottom));display:flex;gap:6px}
  #visFala input{flex:1;min-width:0;border:0;border-radius:12px;padding:12px;font:16px system-ui}
  #visDica{position:absolute;left:0;right:0;top:calc(62px + env(safe-area-inset-top));text-align:center;font:600 13px system-ui;opacity:.85;pointer-events:none;text-shadow:0 1px 4px #000}
  #visPad{position:absolute;width:110px;height:110px;margin:-55px 0 0 -55px;border-radius:50%;border:2px solid #fff6;background:#fff1;display:none;pointer-events:none}
  #visPad i{position:absolute;left:35px;top:35px;width:40px;height:40px;border-radius:50%;background:#fff8}
  #visIni,#visLivroBox{position:fixed;left:16px;right:16px;top:12%;max-width:420px;margin:auto;z-index:9;background:#1d2030;color:#fff;border-radius:16px;padding:18px;font:15px system-ui;box-shadow:0 10px 40px #000a}
  #visIni h2,#visLivroBox h2{margin:0 0 8px;font-size:19px}
  #visIni input,#visLivroBox input,#visLivroBox textarea{width:100%;box-sizing:border-box;border:0;border-radius:10px;padding:11px;margin:6px 0;font:16px system-ui}
  #visLivroBox .ant{max-height:22vh;overflow:auto;background:#0003;border-radius:10px;padding:8px;font-size:13px;white-space:pre-line}
  #visIni .linha,#visLivroBox .linha{display:flex;gap:8px;margin-top:6px}`;
  document.head.append(st);
  const $e = (tag, id, html) => { const o = document.createElement(tag); if (id) o.id = id; if (html) o.innerHTML = html; return o; };
  const ui = $e('div','vis', '<div id="visPad"><i></i></div><button id="visSair">🚪 Sair</button><button id="visLivro">✍️ Livro de visitas</button><div id="visDica"></div>' +
    '<form id="visFala"><input maxlength="160" placeholder="Fale com ele… (peça: pesquisa sobre…, escreve no diário, joga, liga a TV)" autocomplete="off"><button>Enviar</button></form>');
  ui.hidden = true; document.body.append(ui);
  const ini = $e('div','visIni','<h2>🚪 Visitar o robô</h2><p>Você entra no quarto em primeira pessoa. Ele vai parar o que está fazendo pra te receber. Se ele gostar da visita, escreve no diário dele.</p><input id="visNome" maxlength="16" placeholder="Seu apelido"><div class="linha"><button id="visVai">Entrar no quarto</button><button id="visNao" style="background:#444">Cancelar</button></div>');
  ini.hidden = true; document.body.append(ini);
  const lb = $e('div','visLivroBox','<h2>📖 Livro de visitas</h2><div class="ant" id="visAnt"></div><input id="visLN" maxlength="16" placeholder="Seu apelido"><textarea id="visLT" maxlength="300" rows="4" placeholder="Escreva algo pro robô…"></textarea><div class="linha"><button id="visLE">Deixar no livro</button><button id="visLF" style="background:#444">Fechar</button></div>');
  lb.hidden = true; document.body.append(lb);
  const q = id => document.getElementById(id), dica = q('visDica');
  const avisa = (txt, ms=4000) => { dica.textContent = txt; clearTimeout(avisa.t); avisa.t = setTimeout(() => dica.textContent = '', ms); };
  const nomeSalvo = () => { try { return localStorage.getItem('nome') || ''; } catch { return ''; } };

  document.getElementById('visitar')?.addEventListener('click', () => { if (S.on) return; q('visNome').value = nomeSalvo(); ini.hidden = false; });
  q('visNao').onclick = () => ini.hidden = true;
  q('visVai').onclick = () => { const n = q('visNome').value.trim(); if (!n) return q('visNome').focus(); try { localStorage.setItem('nome', n); } catch {} ini.hidden = true; entrar(n); };
  q('visSair').onclick = () => sair(false);

  /* ---------- controles: arrastar à esquerda anda, à direita olha; teclado WASD ---------- */
  let stick = null, olho = null; const teclas = {}; const pad = q('visPad'), knob = pad.firstChild;
  ui.addEventListener('pointerdown', ev => {
    if (ev.target !== ui) return; ui.setPointerCapture(ev.pointerId); S.auto = null;
    if (ev.clientX < innerWidth*.45 && !stick){ stick = {id:ev.pointerId, x:ev.clientX, y:ev.clientY, dx:0, dy:0}; pad.style.display = 'block'; pad.style.left = ev.clientX + 'px'; pad.style.top = ev.clientY + 'px'; }
    else if (!olho) olho = {id:ev.pointerId, x:ev.clientX, y:ev.clientY};
  });
  ui.addEventListener('pointermove', ev => {
    if (stick && ev.pointerId === stick.id){ stick.dx = clamp(ev.clientX-stick.x,-55,55)/55; stick.dy = clamp(ev.clientY-stick.y,-55,55)/55; knob.style.transform = `translate(${stick.dx*35}px,${stick.dy*35}px)`; }
    else if (olho && ev.pointerId === olho.id){ S.vp.yaw -= (ev.clientX-olho.x)*.006; S.vp.pitch = clamp(S.vp.pitch - (ev.clientY-olho.y)*.005, -1, 1); olho.x = ev.clientX; olho.y = ev.clientY; }
  });
  const solta = ev => { if (stick && ev.pointerId === stick.id){ stick = null; pad.style.display = 'none'; knob.style.transform = ''; } if (olho && ev.pointerId === olho.id) olho = null; };
  ui.addEventListener('pointerup', solta); ui.addEventListener('pointercancel', solta);
  addEventListener('keydown', ev => { if (S.on && !/INPUT|TEXTAREA/.test(document.activeElement?.tagName)) teclas[ev.key.toLowerCase()] = true; });
  addEventListener('keyup', ev => { teclas[ev.key.toLowerCase()] = false; });

  /* ---------- colisão: os móveis viram caixas, calculadas na hora de entrar ---------- */
  function obstaculos(){
    const L = [], v = new THREE.Vector3();
    for (const o of cena.children){
      if (o === robo || paredes.includes(o) || o.isLight || o === livro3d) continue;
      const b = new THREE.Box3().setFromObject(o); if (b.isEmpty()) continue; b.getSize(v);
      if (v.y < .25 || b.min.y > 1.1 || v.x > 6 || v.z > 6) continue;
      L.push(b.expandByScalar(.22));
    }
    return L;
  }
  const dentro = (x,z) => S.caixas.some(b => x > b.min.x && x < b.max.x && z > b.min.z && z < b.max.z && b.min.y < 1.2);
  function mover(dx,dz){
    const p = S.vp, preso = dentro(p.x,p.z);
    const nx = clamp(p.x+dx,-3.2,3.2), nz = clamp(p.z+dz,-3.2,3.2);
    if (preso || !dentro(nx,p.z)) p.x = nx;
    if (preso || !dentro(p.x,nz)) p.z = nz;
  }

  /* ---------- câmera em primeira pessoa ---------- */
  function filmar(t){
    if (!S.on) return false;
    const dt = Math.min(.1, S.cam ? t - S.cam : .016); S.cam = t;
    const p = S.vp; let f = 0, l = 0;
    if (stick){ f = -stick.dy; l = stick.dx; }
    if (teclas.w || teclas.arrowup) f += 1; if (teclas.s || teclas.arrowdown) f -= 1;
    if (teclas.d) l += 1; if (teclas.a) l -= 1;
    if (teclas.arrowleft) p.yaw += dt*1.8; if (teclas.arrowright) p.yaw -= dt*1.8;
    if (S.auto){   // caminha sozinho até a mesinha do livro
      const dx = S.auto.x-p.x, dz = S.auto.z-p.z, d = Math.hypot(dx,dz);
      if (d < .1){ p.yaw = girar(p.yaw, S.auto.yaw, .2); if (Math.abs(Math.atan2(Math.sin(S.auto.yaw-p.yaw), Math.cos(S.auto.yaw-p.yaw))) < .05){ const fim = S.auto.fim; S.auto = null; fim && fim(); } }
      else { p.yaw = girar(p.yaw, Math.atan2(dx,dz), 1-Math.exp(-dt*6)); const v = Math.min(d, 1.5*dt); mover(dx/d*v, dz/d*v); S.andou += v; }
    }
    const m = Math.hypot(f,l); if (m > .05){ const k = Math.min(1,m)*1.5*dt/m;
      mover((Math.sin(p.yaw)*f - Math.cos(p.yaw)*l)*k, (Math.cos(p.yaw)*f + Math.sin(p.yaw)*l)*k); S.andou += Math.min(1,m)*1.5*dt; }
    camera.position.set(p.x, 1.55 + Math.sin(S.andou*7)*.018, p.z);
    camera.rotation.order = 'YXZ'; camera.rotation.set(p.pitch, p.yaw + Math.PI, 0);
    paredes.forEach(w => w.visible = true);
    return true;
  }

  /* ---------- a fala e a vida do robô durante a visita ---------- */
  const falar = (txt, t = Date.now()/1000) => { S.fala = txt; S.falaAte = t + Math.min(11, 2.8 + txt.length*.07); };
  const atividade = tipo => (FRASES[tipo] || '').replace(/^\S+\s/,'').split(/[(\n]/)[0].trim().toLowerCase() || 'de boa';

  function entrar(nome){
    const t = Date.now()/1000, e = estado(t);
    Object.assign(S, {on:true, nome, ini:t, pontos:0, msgs:0, livro:'', expulso:false, tarefa:null, chegouT:0, cam:0, andou:0, auto:null, antes:e.tipo, t:0});
    S.vp = {x:2.85, z:-2.5, yaw:Math.atan2(-2.85, 2.5), pitch:0};
    S.caixas = obstaculos();
    S.dorme = ['dormir','deitar','acordar'].includes(e.tipo);
    camera.fov = 72; camera.near = .05; camera.updateProjectionMatrix();
    ui.hidden = false; lb.hidden = true;
    if (S.dorme){ falar('💤 Zzz… (ele está dormindo!)', t); avisa('Ele está dormindo 😴 Você pode andar pelo quarto e deixar um recado no livro de visitas.', 7000); return; }
    S.mix = true; S.fase = 'visita'; S.rv = {x:e.x, z:e.z, yaw:e.yaw}; S.passo = e.passo || 0; S.anda = 0; S.pose = 0; S.tipoCur = 'visita';
    falar('Opa, visita! Oi, ' + nome + '! Eu estava ' + atividade(e.tipo) + ', mas pra você eu paro. Fique à vontade!', t);
    avisa('Arraste à esquerda pra andar e à direita pra olhar. Fale com ele embaixo.', 7000);
  }

  function sair(forcado){
    if (!S.on) return;
    const t = Date.now()/1000, min = Math.max(1, Math.round((t - S.ini)/60));
    const pts = S.pontos + Math.min(3, (t - S.ini)/60*.5), gostou = !S.expulso && pts >= 3;
    S.on = false; ui.hidden = true; lb.hidden = true; stick = olho = null; pad.style.display = 'none';
    camera.fov = 35; camera.near = .1; camera.updateProjectionMatrix();
    const v = lerLS('visitasRobo', []); v.push({nome:S.nome, em:Date.now(), gostou, msgs:S.msgs, min, livro:S.livro ? recorte(S.livro, 120) : '', dormindo:S.dorme}); gravaLS('visitasRobo', v.slice(-30)); envia('/visita', {nome:S.nome, gostou, msgs:S.msgs, min, livro:S.livro});
    if (!S.mix) return;
    if (gostou){
      falar('Valeu pela visita, ' + S.nome + '! Gostei muito! Vou anotar no meu diário agora.', t);
      const linhas = ['Querido diário: hoje recebi a visita de ' + S.nome + '.', 'Conversamos ' + S.msgs + ' vez(es) e ficamos ' + min + ' min juntos.' + (S.livro ? ' Ainda deixou um recado no meu livro!' : ''), 'Eu GOSTEI da visita. Quero que volte! 📔'];
      tarefa({tipo:'diario', p:LOCAIS.desk, yaw:0, dur:linhas.length*5 + 4, linhas, fim:() => {}}, true);
    } else { falar(S.expulso ? 'Hmpf. Tchau.' : 'Valeu por vir, ' + S.nome + '! Volte sempre.', t); S.fase = 'volta'; }
  }

  function tarefa(T, aposSair){ S.tarefa = T; S.chegouT = 0; S.fase = 'tarefa'; S.sai = !!aposSair; }

  const hist = [];
  async function ia(txt, t){   // Gemini pelo Worker; se falhar, cai nas respostas locais
    S.pensa = true; S.fala = '💭 …'; S.falaAte = t + 12;
    const ctl = new AbortController(), cortar = setTimeout(() => ctl.abort(), 9000);
    let r = null;
    try {
      const x = await (await fetch(VAPI + '/chat', {method:'POST', headers:{'Content-Type':'application/json'}, signal:ctl.signal,
        body:JSON.stringify({nome:S.nome, texto:txt, humor:sentir(), atividade:atividade(S.antes), hist})})).json();
      r = x.resposta || null;
    } catch {}
    clearTimeout(cortar); S.pensa = false; S.falaAte = 0;
    if (!S.on) return;
    if (r){ hist.push({t:txt, eu:false}, {t:r, eu:true}); falar(r); } else falar('Hmm, me deu um branco. Pode repetir?');
  }
  function responder(txt){
    const t = Date.now()/1000, s = txt.toLowerCase(), h = sentir();
    S.msgs++;
    if (S.dorme) return falar('💤 Zzz… mmm… (dormindo)', t);
    if (RUIM.test(s) || IMPROPRIO.test(s)){
      S.pontos -= 3;
      if (S.pontos <= -6){ S.expulso = true; falar('Chega. Eu pedi respeito. Vou pedir pra você sair.', t); setTimeout(() => sair(true), 4500); return; }
      return falar(rnd(['Ai… isso doeu no meu circuito.', 'Eu não gostei disso. Vamos conversar numa boa?', 'Se continuar assim eu peço pra você sair, hein.']), t);
    }
    if (S.msgs <= 6) S.pontos += .6; if (POS.test(s)) S.pontos += 1.2;
    const pedido = (re) => s.match(re);
    let m;
    if ((m = pedido(/pesquis\w*\s+(?:sobre\s+|a respeito d[eoa]s?\s+|por\s+)?(.{2,40})/))){
      const tema = m[1].replace(/[?!.]+$/,'').trim();
      if (IMPROPRIO.test(tema)) return falar('Isso eu prefiro não pesquisar.', t);
      const wk = lerWiki(tema);
      falar('Claro! Vou até o computador pesquisar sobre ' + tema + '.', t);
      return tarefa({tipo:'estudar', p:LOCAIS.pc, yaw:-Math.PI/2, dur:14, esperaWk:wk, tema, fim:T => {
        const w = T.esperaWk; return w.titulo ? 'Pesquisei! ' + w.titulo + ': ' + recorte(frases(w.texto)[0] || w.texto, 150) : 'Procurei, mas não achei nada bom sobre ' + tema + '.'; }});
    }
    if (pedido(/pesquis|procur|estud/)) return falar('Sobre o quê? Fala: “pesquisa sobre gatos”, por exemplo.', t);
    if (pedido(/escrev|di[aá]rio|anota/)) return (falar('Boa! Vou lá na mesinha escrever no meu diário.', t), tarefa({tipo:'diario', p:LOCAIS.desk, yaw:0, dur:22, linhas:['Escrevendo: hoje ' + S.nome + ' veio me visitar!', 'Estamos conversando e eu estou feliz de ter companhia.'], fim:() => 'Pronto, anotei no diário!'}));
    if (pedido(/\bjog|game|videogame|computador/)) return (falar('Bora! Vou jogar um pouco no computador.', t), tarefa({tipo:'jogar', p:LOCAIS.pc, yaw:-Math.PI/2, dur:22, fim:() => 'Joguei umas rodadas. Ainda estou aprendendo a mirar!'}));
    if (pedido(/\btv\b|televis|assistir|novela|jornal/)) return (falar('Vou sentar no chão e ver um pouco de TV.', t), tarefa({tipo:'tv', p:LOCAIS.tv, yaw:-Math.PI/2, dur:20, fim:() => 'Gostei do programa! Obrigado pela dica.'}));
    if (pedido(/tchau|at[eé] mais|flw|vou embora|fui/)) return falar('Valeu pela visita! Quando quiser sair é só tocar em “Sair”.', t);
    if (VAPI) return ia(txt, t);
    if (pedido(/\b(oi|ol[aá]|e a[ií]|eai|opa|bom dia|boa tarde|boa noite)\b/)) return falar(rnd(['Oi, ' + S.nome + '! Que bom te ver aqui!', 'E aí, ' + S.nome + '! Tá gostando do quarto?']), t);
    if (pedido(/como (voc[eê]|vc) (est[aá]|ta|t[aá])|tudo bem|como vai/)) return falar('Estou ' + CARA[h][0].replace(/^\S+\s/,'') + '! E você, ' + S.nome + '?', t);
    if (pedido(/seu nome|quem (é|e) (voc[eê]|vc)/)) return falar('Sou o robô que mora neste quarto. Ainda não escolhi um nome. Alguma ideia?', t);
    if (pedido(/o que (voc[eê]|vc) (est[aá]|ta|t[aá]) fazendo|fazendo o que/)) return falar('Antes de você chegar eu estava ' + atividade(S.antes) + '.', t);
    if (pedido(/cama|dorm|sono/)) return falar('Eu durmo naquela cama, no horário de Brasília. Às vezes cochilo também!', t);
    if (pedido(/quarto|casa|decora/)) return falar('Eu adoro meu quarto! Cada coisa aqui eu ganhei ou escolhi com carinho.', t);
    if (pedido(/livro|escrever pra voc/)) return falar('O livro de visitas está na mesinha da frente. Escreve lá, eu leio tudo!', t);
    if (POS.test(s)) return falar(rnd(['Obrigado! Isso me deixa alegre.', 'Que fofo! Minha antena até brilhou.']), t);
    if (s.includes('?')) return falar(rnd(['Boa pergunta! Se quiser, me peça: “pesquisa sobre …” e eu vou no computador.', 'Hmm, não sei de cabeça. Mas posso pesquisar pra você!']), t);
    falar(rnd(['Hmm, “' + recorte(txt, 40) + '”… me conta mais!', 'Interessante! Eu nunca tinha pensado nisso.', 'Entendi! E o que mais?']), t);
  }
  q('visFala').onsubmit = ev => { ev.preventDefault(); const i = ev.target.firstChild, txt = i.value.trim(); if (!txt) return; i.value = ''; responder(txt); };

  /* ---------- livro de visitas ---------- */
  function abrirLivro(){
    if (!S.on) return;
    const perto = Math.hypot(S.vp.x - .75, S.vp.z - 3.05) < 2.1;
    if (!perto){ avisa('Indo até a mesinha do livro…'); S.auto = {x:.5, z:2.0, yaw:Math.atan2(.25, 1.05), fim:mostraLivro}; return; }
    mostraLivro();
  }
  function mostraLivro(){
    const l = lerLS('livroRobo', []);
    if (VAPI) fetch(VAPI + '/livro').then(r => r.json()).then(j => { if (Array.isArray(j) && j.length) q('visAnt').textContent = j.slice(-6).map(x => hm(x.em) + ' — ' + x.nome + ': ' + x.texto).join('\n'); }).catch(() => {});
    q('visAnt').textContent = l.length ? l.slice(-6).map(x => hm(x.em) + ' — ' + x.nome + ': ' + x.texto).join('\n') : 'Ninguém escreveu ainda. Seja o primeiro!';
    q('visLN').value = S.nome; lb.hidden = false;
  }
  q('visLivro').onclick = abrirLivro; q('visLF').onclick = () => lb.hidden = true;
  q('visLE').onclick = () => {
    const nome = q('visLN').value.trim() || S.nome, texto = q('visLT').value.trim(); if (!texto) return;
    const l = lerLS('livroRobo', []); l.push({nome, texto, em:Date.now()}); gravaLS('livroRobo', l.slice(-40)); envia('/livro', {nome, texto});
    S.livro = texto; S.pontos += POS.test(texto) ? 3 : 1; if (RUIM.test(texto) || IMPROPRIO.test(texto)) S.pontos -= 4;
    q('visLT').value = ''; lb.hidden = true;
    if (S.dorme) avisa('Recado deixado! Ele lê quando acordar 💌', 5000);
    else falar(RUIM.test(texto) ? 'Li o que escreveu… não gostei.' : (POS.test(texto) ? 'Li seu recado e amei! Vou guardar no coração… e no diário.' : 'Li seu recado, ' + nome + '! Obrigado por escrever.'));
  };

  /* ---------- o corpo do robô: sobrepõe a rotina enquanto há visita ---------- */
  function ajusta(e, t){
    const dt = Math.min(.1, S.t ? t - S.t : .016); S.t = t;
    if (!S.mix) return;
    const r = S.rv; let px, pz, yaw, tipo = 'visita', quer = false;
    if (S.fase === 'visita'){
      const dx = r.x - S.vp.x, dz = r.z - S.vp.z, d = Math.hypot(dx,dz) || 1;
      if (d > 2.6 || d < 1.1){ px = S.vp.x + dx/d*1.7; pz = S.vp.z + dz/d*1.7; } else { px = r.x; pz = r.z; }
      px = clamp(px,-3.1,3.1); pz = clamp(pz,-3.1,3.1); yaw = Math.atan2(S.vp.x - r.x, S.vp.z - r.z);
    } else if (S.fase === 'tarefa'){ const L = S.tarefa; px = L.p.x; pz = L.p.z; yaw = L.yaw; tipo = L.tipo; quer = true; }
    else { px = e.x; pz = e.z; yaw = e.yaw; }
    const dx = px - r.x, dz = pz - r.z, d = Math.hypot(dx,dz), chegou = d < .08;
    if (quer && chegou) S.pose = Math.min(1, S.pose + dt/1.2); else if (S.pose > 0) S.pose = Math.max(0, S.pose - dt/1.2);
    let tOut = 'visita';
    if (!chegou && S.pose <= .02){
      const v = Math.min(d, VEL*dt); r.x += dx/d*v; r.z += dz/d*v; S.passo += v*5; S.anda = Math.min(1, S.anda + dt*4);
      r.yaw = girar(r.yaw, Math.atan2(dx,dz), 1-Math.exp(-dt*8)); tOut = 'andar';
    } else {
      S.anda = Math.max(0, S.anda - dt*4); r.yaw = girar(r.yaw, yaw, 1-Math.exp(-dt*5));
      if (quer){ S.tipoCur = tipo; tOut = tipo; if (S.pose >= 1 && !S.chegouT) S.chegouT = t; } else if (S.pose > .02) tOut = S.tipoCur;
    }
    // terminou o que estava fazendo?
    if (S.fase === 'tarefa' && S.chegouT){
      const L = S.tarefa, passou = t - S.chegouT;
      if (passou > L.dur && (!L.esperaWk || L.esperaWk.pronto || passou > L.dur + 10)){
        const msg = L.fim(L); S.tarefa = null; S.chegouT = 0; S.fase = S.sai ? 'volta' : 'visita';
        if (msg) falar(msg, t);
      }
    }
    if (S.fase === 'volta' && chegou && S.pose <= .02){ S.mix = false; S.fase = ''; }
    Object.assign(e, {x:r.x, z:r.z, yaw:r.yaw, passo:S.passo, anda:S.anda, tipo:tOut, pose:tOut === 'andar' ? 0 : (tOut === 'visita' ? 1 : S.pose),
                      s:S.chegouT ? t - S.chegouT : 0, chegou:0});
  }
  function balao(t){
    if (!S.mix && !(S.on && S.dorme)) return null;
    if (S.fase === 'tarefa' && S.chegouT && S.tarefa.linhas && t >= S.falaAte){
      const i = Math.floor((t - S.chegouT - 1)/5), l = S.tarefa.linhas[i]; if (l) return {txt:l, pensando:false};
    }
    if (t < S.falaAte) return {txt:S.fala, pensando:S.dorme || S.pensa};
    if (S.fase === 'tarefa' && S.tarefa?.tipo === 'estudar' && S.chegouT) return {txt:'Pesquisando sobre ' + S.tarefa.tema + '…', pensando:true};
    return null;
  }
  return {filmar, ajusta, balao, ativo:() => S.on || S.mix, acenar:t => S.on && S.fase === 'visita' && t - S.ini < 4};
}
