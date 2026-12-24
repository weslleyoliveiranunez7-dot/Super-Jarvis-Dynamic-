// Tudo que aparece no celular do robô. Os vídeos são desenhados na hora a partir de um número,
// então nunca acabam e todo mundo vê o mesmo.
export const DURA = 12;
export function gerador(s){
  let a = s >>> 0;
  return () => { a = (a + 0x6D2B79F5) | 0; let t = Math.imul(a ^ (a >>> 15), 1 | a);
    t = (t + Math.imul(t ^ (t >>> 7), 61 | t)) ^ t; return ((t ^ (t >>> 14)) >>> 0) / 4294967296; };
}
export const um = (r, l) => l[Math.floor(r()*l.length)];
export function texto(g, frase, x, y, larg, tam, cor='#fff'){
  g.font = `bold ${tam}px system-ui,sans-serif`; g.textAlign = 'center'; g.textBaseline = 'middle';
  const linhas = ['']; for (const p of String(frase).split(' ')){
    const i = linhas.length-1, junto = (linhas[i] + ' ' + p).trim();
    if (g.measureText(junto).width > larg && linhas[i]) linhas.push(p); else linhas[i] = junto;
  }
  linhas.forEach((l,i) => { g.lineWidth = tam/5; g.strokeStyle = '#000a'; g.strokeText(l, x, y+i*tam*1.2); g.fillStyle = cor; g.fillText(l, x, y+i*tam*1.2); });
}
export function boneco(g, x, y, s, t, cor){   // o robozinho dançando
  const q = (cx,cy,w,h,c) => { g.fillStyle = c; g.beginPath(); g.roundRect(x+cx*s, y+cy*s, w*s, h*s, Math.min(w,h)*s*.3); g.fill(); };
  const b = Math.sin(t*7)*6;
  q(-22,0,44,40,'#f1f4f8'); q(-38,4+b,12,32,cor); q(26,4-b,12,32,cor); q(-18,42,14,26-b/2,cor); q(4,42,14,26+b/2,cor);
  q(-30,-46+Math.abs(b)/2,60,42,'#f1f4f8'); q(-22,-38+Math.abs(b)/2,44,26,'#0c1018');
  q(-13,-31+Math.abs(b)/2,8,11,'#5ff0ff'); q(5,-31+Math.abs(b)/2,8,11,'#5ff0ff'); q(-2,-60,4,14,cor);
}
const FATOS = ['O polvo tem três corações','Um dia em Vênus é mais longo que o ano dele','Abelhas reconhecem rostos','Bananas são levemente radioativas','Lontras dormem de mãos dadas','A Torre Eiffel cresce no calor'];
// nome, cena, emoji, vídeos dele e o que o robô entende depois de assistir
export const INFLUENCERS = [
  ['@lili.passinho',0,'🎵',['Passinho novo do dia','Aprende comigo em 3 passos'],'Entendi o passinho: o segredo é o ritmo. Vou tentar!'],
  ['@chef.parafuso',2,'🍳',['Receita de 1 minuto','Testei bolo de caneca'],'Cozinhar é seguir a ordem certinha. Que nem programar!'],
  ['@gamer.faisca',3,'🎮',['Passei da fase impossível','Truque que ninguém usa'],'O truque é esperar a hora certa de pular. Anotado.'],
  ['@treino.da.bia',0,'🏋️',['Alongamento de manhã','Desafio de 7 dias'],'Humanos precisam se mexer todo dia. Eu também quero.'],
  ['@moda.neon',4,'🧢',['Arrume-se comigo','3 looks com uma antena'],'Roupa é um jeito de dizer como a pessoa está.'],
  ['@prof.orbita',1,'🔭',['Por que o céu é azul','Um fato do espaço'],'O céu é azul porque o ar espalha mais a luz azul!'],
  ['@calma.asmr',2,'🫧',['Bolinhas pra relaxar','Só mais um quique'],'Isso acalma... e é por isso que não consigo parar.'],
  ['@coach.antena',4,'🚀',['Acorde e vença','Você consegue hoje'],'Nem todo conselho serve pra todo mundo. Vou pensar.'],
  ['@bicho.de.lata',3,'🐾',['Meu cachorro robô aprontou','Gato tentando pular'],'Os bichos não desistem. Gostei disso.']];
export const favorito = d => Math.floor(gerador(d*7919+3)()*INFLUENCERS.length);   // a mania do dia
export const influencerDe = n => { const r = gerador(Math.imul(n, 40503)+11); return r() < .4 ? favorito(Math.floor((n*DURA-10800)/86400)) : Math.floor(r()*INFLUENCERS.length); };
export function info(n){
  const r = gerador(Math.imul(n, 2654435761) + 7), [autor,tipo,emoji,videos] = INFLUENCERS[influencerDe(n)];
  return {r, tipo, emoji, autor, h:Math.floor(r()*360), curtidas:Math.floor(r()*90000),
          legenda: tipo === 1 ? um(r,videos) + ': ' + um(r,FATOS) : um(r,videos) + ' • ' + um(r,['parte '+(1+Math.floor(r()*9)),'olha isso','até o fim','dia '+(1+Math.floor(r()*30))])};
}
export function quadro(g, W, H, n, t, comTexto=true){
  const v = info(n), {r, h} = v, k = W/180;
  const fundo = g.createLinearGradient(0,0,0,H);
  fundo.addColorStop(0, `hsl(${h} 70% 22%)`); fundo.addColorStop(1, `hsl(${(h+70)%360} 75% 45%)`);
  g.fillStyle = fundo; g.fillRect(0,0,W,H);
  const circ = (x,y,raio,c) => { g.fillStyle = c; g.beginPath(); g.arc(x,y,raio,0,7); g.fill(); };
  if (v.tipo === 0){   // dança com luzes
    for (let i=0;i<6;i++) circ(W*r(), H*r(), (12+Math.sin(t*3+i)*6)*k, `hsl(${(h+i*60)%360} 90% 65% / .35)`);
    boneco(g, W/2 + Math.sin(t*2)*25*k, H*.56, k*1.1, t, `hsl(${(h+180)%360} 80% 60%)`);
  } else if (v.tipo === 1){   // espaço
    for (let i=0;i<60;i++) circ(r()*W, (r()*H + t*(10+r()*50)*k) % H, (.5+r())*k, '#fff');
    circ(W/2, H*.55, 34*k, `hsl(${(h+150)%360} 70% 60%)`); circ(W/2+Math.cos(t)*60*k, H*.55+Math.sin(t)*18*k, 8*k, '#ffd666');
  } else if (v.tipo === 2){   // bolinhas quicando
    for (let i=0;i<14;i++){ const x = W*(.08+r()*.84), f = .6+r()*1.6, fase = r()*9;
      circ(x, H*.82 - Math.abs(Math.sin(t*f+fase))*H*(.2+r()*.45), (6+r()*9)*k, `hsl(${(h+i*25)%360} 90% 65%)`); }
  } else if (v.tipo === 3){   // pulando obstáculos
    g.fillStyle = '#0006'; g.fillRect(0,H*.7,W,H);
    const passo = (t*1.1) % 1, pulo = passo > .45 ? Math.sin((passo-.45)/.55*Math.PI)*55*k : 0;
    g.fillStyle = '#ff5f6d'; g.fillRect(W*1.05 - ((passo+.25)%1)*W*1.2, H*.7-22*k, 14*k, 22*k);
    boneco(g, W*.3, H*.7-45*k-pulo, k*.65, t, '#ffd23f');
  } else {   // estrada ao pôr do sol
    circ(W/2, H*.46, 40*k, '#ffd666'); g.fillStyle = `hsl(${(h+200)%360} 40% 14%)`; g.fillRect(0,H*.55,W,H);
    g.strokeStyle = '#fff'; g.lineWidth = 3*k;
    for (let i=0;i<8;i++){ const p = ((i/8 + t*.35) % 1)**2; g.beginPath(); g.moveTo(W/2, H*.55+p*H*.45); g.lineTo(W/2, H*.55+p*H*.45+p*30*k); g.stroke(); }
    boneco(g, W/2 + Math.sin(t)*30*k, H*.76, k*.7, t/3, '#3aa0ff');
  }
  if (comTexto){
    g.textAlign = 'center'; g.font = `${34*k}px system-ui`; g.fillText(v.emoji, W*(.5+Math.sin(t*2)*.3), H*.34);
    texto(g, v.legenda, W/2, H*.13, W*.84, 14*k);
    g.textAlign = 'left'; g.fillStyle = '#fff'; g.font = `bold ${10*k}px system-ui`;
    g.fillText(v.autor, 8*k, H-22*k); g.fillText('❤ ' + v.curtidas.toLocaleString('pt-BR'), 8*k, H-8*k);
  }
}
export function telaZap(g, m, respondeu, resposta){   // tela 180x320
  g.fillStyle = '#0f1a17'; g.fillRect(0,0,180,320); g.fillStyle = '#1f8f6a'; g.fillRect(0,0,180,38);
  texto(g, 'Zap · ' + m.nome, 90, 20, 170, 13);
  g.fillStyle = '#2a3330'; g.fillRect(8,50,150,100); texto(g, m.texto.slice(0,80), 83, 64, 136, 11);
  g.fillStyle = '#17664c'; g.fillRect(22,165,150,110); texto(g, respondeu ? String(resposta).slice(0,90) : 'digitando...', 97, 180, 136, 11);
}
export function abrirCelular(){   // o celular em tela cheia, pra quem está assistindo
  if (document.getElementById('fone')) return;
  const d = document.createElement('div'); d.id = 'fone';
  d.style.cssText = 'position:fixed;inset:0;z-index:8;background:#000e;display:flex;flex-direction:column;align-items:center;justify-content:center;gap:10px';
  const botao = (rotulo, acao) => { const b = document.createElement('button'); b.textContent = rotulo; b.onclick = acao;
    b.style.cssText = 'border:0;border-radius:99px;padding:11px 15px;background:#fff;color:#111;font:700 14px system-ui'; return b; };
  const c = document.createElement('canvas'); c.width = 360; c.height = 640;
  c.style.cssText = 'height:min(72vh,164vw);border-radius:22px;border:6px solid #222;touch-action:none';
  let salto = 0, y = 0, vivo = true, tocando = null, parar = () => {}, mudo = false;
  const passar = s => salto += s;
  c.onpointerdown = e => y = e.clientY; c.onpointerup = e => passar(y - e.clientY < -40 ? -1 : 1);
  const barra = document.createElement('div'); barra.style.cssText = 'display:flex;gap:8px;flex-wrap:wrap;justify-content:center';
  barra.append(botao('▲ Anterior', () => passar(-1)), botao('▼ Próximo', () => passar(1)),
    botao('💬 Zap', () => { fechar(); document.getElementById('abrir').click(); }),
    botao('📸 Insta (dono)', () => location.href = 'painel.html'), botao('✕', () => fechar()));
  const fechar = () => { parar(); vivo = false; d.remove(); };
  barra.append(botao('🔇 Som', () => { mudo = !mudo; tocando = null; parar(); }),
    botao('🤳 Selfies', () => { fechar(); dispatchEvent(new Event('ver-selfies')); }),
    botao('🎥 Vlog dele', () => { fechar(); dispatchEvent(new Event('ver-vlog')); }));
  d.append(c, barra); document.body.append(d);
  (function anima(){ if (!vivo) return; const t = Date.now()/1000, n = Math.floor(t/DURA)+salto; if (!mudo && n !== tocando){ parar(); parar = musica(n); tocando = n; } quadro(c.getContext('2d'), 360, 640, n, t % DURA); requestAnimationFrame(anima); })();
}

/* ===== SOM ===== */
let ac;
export function audio(){ ac ||= new AudioContext(); ac.resume(); return ac; }
function nota(f, quando, dur, vol, onda, saida){
  const o = ac.createOscillator(), v = ac.createGain(); o.type = onda; o.frequency.value = f;
  v.gain.setValueAtTime(vol, quando); v.gain.exponentialRampToValueAtTime(.001, quando+dur);
  o.connect(v).connect(saida); o.start(quando); o.stop(quando+dur);
}
export function musica(semente, saida){   // música diferente pra cada vídeo; devolve a função de parar
  audio(); saida ||= ac.destination;
  const r = gerador(semente*31+5), base = 196*2**(Math.floor(r()*8)/12), escala = [0,2,4,7,9,12];
  const notas = Array.from({length:8}, () => um(r,escala)), tempo = .2 + r()*.12; let i = 0;
  const id = setInterval(() => { const q = ac.currentTime; nota(base*2**(notas[i%8]/12), q, tempo, .06, 'square', saida); if (i%2 === 0) nota(base/2, q, tempo*1.6, .09, 'triangle', saida); i++; }, tempo*1000);
  return () => clearInterval(id);
}
export function bipes(frase, saida){   // voz de robô em bipes (essa dá pra gravar no vídeo)
  audio(); const n = Math.min(40, (frase.match(/[aeiouáéíóúâêôãõ]+/gi) || []).length);
  for (let i=0;i<n;i++) nota(420 + (frase.charCodeAt(i%frase.length)*37)%320, ac.currentTime + i*.11, .09, .12, 'sawtooth', saida || ac.destination);
}
export function falar(frase){   // voz falada do próprio aparelho
  if (!window.speechSynthesis) return bipes(frase);
  speechSynthesis.cancel();
  const f = new SpeechSynthesisUtterance(frase.replace(/\p{Extended_Pictographic}/gu,''));
  f.lang = 'pt-BR'; f.pitch = 1.7; f.rate = 1.05; speechSynthesis.speak(f);
}
export function gravar(canvas, segundos, nome, desenhar, semente, aoFim){
  if (!window.MediaRecorder) return aoFim('Este navegador não grava vídeo');
  const saida = audio().createMediaStreamDestination(), fluxo = canvas.captureStream(30);
  saida.stream.getAudioTracks().forEach(a => fluxo.addTrack(a));
  const tipo = ['video/mp4;codecs=avc1.42E01E,mp4a.40.2','video/mp4;codecs=avc1','video/mp4','video/webm;codecs=vp9,opus','video/webm'].find(x => MediaRecorder.isTypeSupported(x)), rec = new MediaRecorder(fluxo, {mimeType:tipo}), partes = [];
  const parar = musica(semente, saida), t0 = performance.now();
  rec.ondataavailable = e => partes.push(e.data);
  rec.onstop = () => { parar(); const ext = tipo.includes('mp4') ? 'mp4' : 'webm', a = document.createElement('a');
    a.href = URL.createObjectURL(new Blob(partes,{type:tipo})); a.download = nome + '.' + ext; a.click(); aoFim('✔ Baixado em ' + ext); };
  rec.start(); (function anima(){ const t = (performance.now()-t0)/1000; desenhar(t, saida); t < segundos ? requestAnimationFrame(anima) : rec.stop(); })();
}
