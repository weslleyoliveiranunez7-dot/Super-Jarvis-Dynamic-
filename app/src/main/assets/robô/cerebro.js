// O CÉREBRO: uma rede neural que escolhe o que o robô faz e aprende se foi bom.
// Ela revive a vida dele desde o começo a partir do relógio, então todo mundo vê as mesmas decisões.
export const ACOES = ['dormir','jogar','estudar','diario','celular','tv','conversar','vlog','selfie','janela','controle','descansar'];
export const NECESSIDADES = ['sono','tédio','solidão','curiosidade','vontade de criar'];
// quanto cada ação mata cada necessidade: é o "corpo" dele. Quando usar, quem decide é a rede.
const EFEITO = [[0,0,0,0,0],[0,.6,0,.1,0],[0,.2,0,.7,0],[0,0,.1,.1,.5],[0,.5,.2,.2,0],[0,.45,.15,.2,0],
  [0,.2,.7,0,0],[0,.2,.3,0,.7],[0,.2,.2,0,.4],[0,.2,.1,.3,0],[0,.25,0,0,.2],[0,.15,0,0,0]];
const SOBE = [.005,.035,.022,.018,.016];
const JANELA = 300, NASCEU = Date.UTC(2026,11,16,3)/1000, INFANCIA = 30*288;
const W0 = Math.floor(NASCEU/JANELA) - INFANCIA;   // antes de estrear ele já viveu 30 dias aprendendo
let s = 12345; const acaso = () => { s = (s + 0x6D2B79F5) | 0; let t = Math.imul(s ^ (s >>> 15), 1 | s);
  t = (t + Math.imul(t ^ (t >>> 7), 61 | t)) ^ t; return ((t ^ (t >>> 14)) >>> 0) / 4294967296; };
const N = 9, H = 14;
const W1 = Array.from({length:H}, () => Array.from({length:N}, () => acaso() - .5));
const W2 = ACOES.map(() => Array.from({length:H}, () => (acaso() - .5)*.2));
const nec = [.2,.5,.4,.5,.4], gosto = [0,0,0,0,0,0], vida = [];
function viver(w){
  const hora = (((w*JANELA - 10800) % 86400) + 86400) % 86400 / 3600, noite = hora >= 22 || hora < 6;
  const x = [...nec, Math.sin(hora/24*6.283), Math.cos(hora/24*6.283), noite ? 1 : 0, 1];
  const h = W1.map(p => Math.tanh(p.reduce((a,v,i) => a + v*x[i], 0)));
  const q = W2.map(p => p.reduce((a,v,i) => a + v*h[i], 0));
  const antes = vida.slice(-3).map(v => v.a);
  let a = 0, melhor = -1e9;
  q.forEach((v,i) => {   // o que ele espera sentir + um impulso imprevisível
    const nota = v - Math.log(-Math.log(acaso()*.999998 + 1e-6))*.05;
    if (nota > melhor){ melhor = nota; a = i; }
  });
  const sono = nec[0];
  const seguiu = antes[2] === 0 ? .2 : 0;
  let premio = a === 0 ? (noite ? .35 + sono*.6 + seguiu : sono*sono*.5 - .2)
    : EFEITO[a].reduce((t,e,i) => t + e*nec[i], 0)*.6 - (noite ? .2 + sono*.5 : sono*sono*.6) - antes.filter(b => b === a).length*.09;
  // aprender: corrige os pesos pelo erro entre o que esperava e o que sentiu
  const erro = Math.max(-1, Math.min(1, premio - q[a])), taxa = .04, velho = [...W2[a]];
  for (let j=0;j<H;j++){
    W2[a][j] += taxa*erro*h[j];
    const d = taxa*erro*velho[j]*(1 - h[j]*h[j]);
    for (let i=0;i<N;i++) W1[j][i] += d*x[i];
  }
  EFEITO[a].forEach((e,i) => nec[i] = Math.max(0, Math.min(1, nec[i] + (a ? SOBE[i] - e*.12 : i ? SOBE[i]*.2 : noite ? -.014 : -.006))));
  let canal = 0, m = -1e9;   // canal de TV: ele vai pegando gosto pelo que assiste
  gosto.forEach((g,i) => { const v = g + acaso()*.6; if (v > m){ m = v; canal = i; } });
  if (a === 5){ gosto.forEach((_,i) => gosto[i] *= .995); gosto[canal] = Math.min(1, gosto[canal] + (acaso() - .4)*.2); }
  const forte = nec.indexOf(Math.max(...nec));
  vida.push({a, acao:ACOES[a], canal, forte:NECESSIDADES[forte], nivel:Math.round(nec[forte]*100), sono:Math.round(nec[0]*100)});
}
export function decisao(w){   // w = número da janela de 5 minutos
  const i = Math.max(0, w - W0);
  while (vida.length <= i) viver(W0 + vida.length);
  return vida[i];
}
