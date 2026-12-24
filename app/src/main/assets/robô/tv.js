// Televisão com programas desenhados na hora. Cada programa dura 30 s e nunca acaba.
import {gerador, um, texto, boneco, musica} from './celular.js';
export const CANAIS = ['Jornal Robô','Cozinha','Esporte','Infantil','Natureza','Variedades'];
// grade fixa de cada canal: [hora que começa, programa, cena]. cena 6 = novela
const GRADE = [
  [[0,'Reprise da madrugada',0],[6,'Bom Dia Robô',0],[9,'Perguntas da Manhã',5],[12,'Jornal do Almoço',0],[14,'Documentário',4],[19,'Jornal da Noite',0],[22,'Jornal Fim de Noite',0]],
  [[0,'Receitas repetidas',1],[7,'Café da Manhã',1],[11,'Almoço na Lata',1],[15,'Lanche da Tarde',1],[19,'Jantar Rápido',1]],
  [[0,'Melhores Momentos',2],[8,'Treino ao Vivo',2],[12,'Mesa do Esporte',0],[16,'Jogo da Tarde',2],[21,'Jogo da Noite',2]],
  [[0,'Desenhos na madrugada',3],[7,'Turma do Parafuso',3],[10,'Quiz Kids',5],[14,'Sessão Animada',3],[18,'Gato e Antena',3]],
  [[0,'Aquário relaxante',4],[8,'Mundo Azul',4],[13,'Cientistas Mirins',5],[17,'Expedição Recife',4]],
  [[0,'Clássicos',3],[9,'Manhã com Dona Lata',1],[13,'Show de Perguntas',5],[18,'Vale a Pena Ligar de Novo',6],[20,'Coração de Lata',6],[21,'Auditório Robô',5]]];
const TEMAS = ['chuva na cidade','economia de bateria','feira de ciências','trânsito de drones','festa do bairro','descoberta no espaço','plantas em casa','campeonato de robôs'];
export function agoraNa(canal, t){
  const br = t - 10800, d = Math.floor(br/86400), h = ((br % 86400) + 86400) % 86400 / 3600, grade = GRADE[canal];
  let i = 0; while (i+1 < grade.length && grade[i+1][0] <= h) i++;
  let [inicio, nome, cena] = grade[i]; const fds = d % 7 === 2 || d % 7 === 3;
  if (fds && inicio === 6) nome = 'Sábado e Domingo Robô';
  const r = gerador(d*101 + canal*13 + i);
  return {d, h, nome, cena, aSeguir: grade[(i+1)%grade.length], tema: um(r,TEMAS), capitulo: d - 20800};
}
function novela(g, p, t){
  const s = t % 30, r = gerador(p.capitulo*31 + Math.floor(t/30));
  g.fillStyle = '#5a2a44'; g.fillRect(0,0,320,180); g.fillStyle = '#8c5a38'; g.fillRect(0,135,320,45);
  boneco(g,85,105,1,s/6,'#ff7ab8'); boneco(g,235,105,1,s/7,'#3aa0ff');
  const falas = ['Você mexeu no meu parafuso!','Eu preciso contar um segredo...','Nunca mais atualizo sem você.','Aquela antena não era sua!','Volta pra tomada comigo?','Seu irmão gêmeo voltou!'];
  texto(g,'Capítulo ' + p.capitulo,160,15,300,12); texto(g,um(r,falas),160,40,290,16);
}
function guia(t, canal){
  const p = agoraNa(canal,t);
  return 'Agora: ' + p.nome + ' • Tema de hoje: ' + p.tema + '\nA seguir às ' + p.aSeguir[0] + 'h: ' + p.aSeguir[1] + '\nGrade de hoje: ' + GRADE[canal].map(x => x[0] + 'h ' + x[1]).join(' · ');
}
const PERGUNTAS = [['Quantos corações tem um polvo?','Três'],['Qual planeta tem anéis famosos?','Saturno'],['Quanto é 7 x 8?','56'],['Qual o maior animal do mundo?','Baleia-azul'],['Capital do Brasil?','Brasília'],['Quantas patas tem uma aranha?','Oito']];
function desenharCena(g, canal, t){
  const n = Math.floor(t/30), s = t % 30, r = gerador(Math.imul(n*8+canal, 2654435761));
  const ret = (x,y,w,h,c) => { g.fillStyle = c; g.fillRect(x,y,w,h); };
  const circ = (x,y,a,c) => { g.fillStyle = c; g.beginPath(); g.arc(x,y,a,0,7); g.fill(); };
  if (canal === 0){
    ret(0,0,320,180,'#123a63'); boneco(g,70,100,1,s/3,'#e0483e'); ret(30,135,100,45,'#8c5a38');
    const m = um(r,['Gato de lata','Robozinho','Cientista','Padeiro','Astronauta'])+' '+um(r,['descobre','esquece','constrói','adota','pinta'])+' '+um(r,['um foguete','uma nuvem','um dinossauro','a própria antena','uma pizza gigante']);
    texto(g,m,220,55,170,17); ret(0,150,320,30,'#c62828'); texto(g,'PLANTÃO • '+m+' • mais detalhes já já',320-(s*60)%900+200,165,2000,13);
  } else if (canal === 1){
    ret(0,0,320,180,'#f3c98b'); ret(0,125,320,55,'#7a4a2c'); ret(115,85,90,50,'#555b66'); ret(105,80,110,8,'#2b303b');
    for (let i=0;i<8;i++) circ(130+i*9, 75-((s*18+i*13)%55), 4+i%3, '#fff9');
    boneco(g,55,95,.9,s/2,'#3fbf5a');
    const prato = um(r,['Bolo de cenoura','Sopa de parafuso','Cuscuz com ovo','Tapioca recheada','Brigadeiro']);
    texto(g,prato,160,20,300,18); texto(g,['Separe os ingredientes','Misture com carinho','Leve ao fogo','Está pronto!'][Math.floor(s/7.5)],160,160,300,14);
  } else if (canal === 2){
    ret(0,0,320,180,'#2e8b45'); g.strokeStyle = '#fff8'; g.lineWidth = 2; g.strokeRect(10,30,300,140); g.beginPath(); g.moveTo(160,30); g.lineTo(160,170); g.stroke();
    const bx = 160+Math.sin(s*1.1+n)*130, by = 100+Math.sin(s*1.9)*55;
    for (let i=0;i<10;i++){ const x = (i<5?80:240)+Math.sin(s*r()*2+i)*40+(bx-160)*.35, y = 45+(i%5)*28+Math.sin(s+i)*9; circ(x,y,7,i<5?'#ffd23f':'#3aa0ff'); }
    circ(bx,by,4,'#fff'); texto(g,'AZUL '+Math.floor(s/(11+r()*15))+' x '+Math.floor(s/(9+r()*20))+' AMARELO',160,15,300,14);
  } else if (canal === 3){
    ret(0,0,320,180,'#8fd3ff'); ret(0,130,320,50,'#63b35a'); circ(270,35,20,'#ffe066');
    const x = (s*55+r()*300)%400-40;
    boneco(g,x,110-Math.abs(Math.sin(s*5))*14,.7,s,'#ff7ab8'); circ(x-75,115,16,'#ff9a1f'); circ(x-63,100,10,'#ff9a1f'); ret(x-72,88,5,10,'#ff9a1f'); ret(x-60,88,5,10,'#ff9a1f');
    texto(g,um(r,['O gato atrás do robô','Corre, antena!','A grande fuga','Cadê meu parafuso?']),160,20,300,18);
  } else if (canal === 4){
    ret(0,0,320,180,'#06466b');
    for (let i=0;i<9;i++){ const d = i%2?1:-1, x = ((s*(15+r()*30)*d + r()*360) % 360 + 360) % 360 - 20, y = 40+r()*120, c = `hsl(${r()*360} 80% 60%)`;
      circ(x,y,10,c); g.beginPath(); g.moveTo(x-d*8,y); g.lineTo(x-d*20,y-8); g.lineTo(x-d*20,y+8); g.fill(); circ(x+d*5,y-3,2,'#000'); }
    texto(g,um(r,['Vida no fundo do mar','Recifes de coral','Peixes em viagem','O oceano à noite']),160,18,300,16);
  } else {
    ret(0,0,320,180,'#4b2a7b'); const [p,resp] = um(r,PERGUNTAS);
    texto(g,p,160,45,290,19); texto(g, s < 18 ? String(Math.ceil(18-s)) : resp, 160,120,290,s < 18 ? 40 : 28,'#ffd666');
  }
}
export function programa(g, canal, t){   // tela 320x180
  const p = agoraNa(canal,t);
  if (p.cena === 6) novela(g,p,t); else desenharCena(g, p.cena, t + p.d*30);
  g.fillStyle = '#000b'; g.fillRect(0,166,320,14); g.fillStyle = '#fff'; g.font = 'bold 9px system-ui'; g.textBaseline = 'middle';
  g.textAlign = 'left'; g.fillText(p.nome + ' • ' + p.tema, 5, 173);
  g.textAlign = 'right'; g.fillText((canal+1)+' '+CANAIS[canal] + ' ' + String(Math.floor(p.h)).padStart(2,'0') + ':' + String(Math.floor(p.h*60)%60).padStart(2,'0'), 315, 173);
}
export function abrirTV(estado){   // tela grande com o controle remoto
  if (document.getElementById('tvCheia')) return;
  const d = document.createElement('div'); d.id = 'tvCheia';
  d.style.cssText = 'position:fixed;inset:0;overflow:auto;z-index:8;background:#000e;display:flex;flex-direction:column;align-items:center;justify-content:center;gap:14px';
  const c = document.createElement('canvas'); c.width = 640; c.height = 360; c.style.cssText = 'width:96vw;max-width:720px;border:8px solid #15171d;border-radius:12px';
  const controle = document.createElement('div'); controle.style.cssText = 'display:grid;grid-template-columns:repeat(3,76px);gap:8px;padding:14px;background:#22252e;border-radius:24px';
  let vivo = true, som = false, tocando = -1, parar = () => {};
  const botao = (rotulo, acao) => { const b = document.createElement('button'); b.textContent = rotulo; b.onclick = acao; b.style.cssText = 'border:0;border-radius:14px;padding:13px 0;background:#3a3f4d;color:#fff;font:700 15px system-ui'; controle.append(b); };
  const ir = x => estado.canal = (x + CANAIS.length) % CANAIS.length;
  const atual = () => estado.canal ?? 0;
  botao('CH −', () => ir(atual()-1)); botao('🔇 Som', () => { som = !som; tocando = -1; parar(); }); botao('CH +', () => ir(atual()+1));
  CANAIS.forEach((_,i) => botao(String(i+1), () => ir(i)));
  botao('⏻ TV', () => { estado.ligada = !estado.ligada; }); botao('Auto', () => estado.canal = null); botao('✕ Sair', () => { vivo = false; parar(); d.remove(); });
  const info = document.createElement('div'); info.style.cssText = 'color:#fff;font:13px/1.4 system-ui;white-space:pre-line;padding:0 14px;max-width:720px';
  estado.ligada = true; d.append(c, info, controle); document.body.append(d);
  const g = c.getContext('2d'); g.scale(2,2);
  (function anima(){ if (!vivo) return;
    const t = Date.now()/1000, canal = estado.canal ?? estado.auto(t);
    if (som && estado.ligada && canal !== tocando){ parar(); parar = musica(canal*100 + 3); tocando = canal; }
    if (!estado.ligada){ parar(); tocando = -1; g.fillStyle = '#05060a'; g.fillRect(0,0,320,180); } else programa(g, canal, t);
    const txt = guia(t, canal); if (info.textContent !== txt) info.textContent = txt;
    requestAnimationFrame(anima); })();
}
