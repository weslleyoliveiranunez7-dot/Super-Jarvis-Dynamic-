// Selfies e vlogs do robô, em 3D, com tripé
export function criar({THREE, cena, camera, renderer, cabeca, corpo, pernas, bracos, fone, Cel, sorte}){
  const tripe = new THREE.Group(), preto = new THREE.MeshStandardMaterial({color:0x15171d});
  for (let i=0;i<3;i++){ const p = new THREE.Mesh(new THREE.CylinderGeometry(.015,.015,.95,8), preto), a = i*2.094;
    p.position.set(Math.sin(a)*.14, .45, Math.cos(a)*.14); p.rotation.set(-Math.cos(a)*.3, 0, Math.sin(a)*.3); tripe.add(p); }
  cena.add(tripe); tripe.visible = false;
  const suave = k => { k = Math.min(1, Math.max(0, k)); return k*k*(3-2*k); };
  const cab = new THREE.Vector3(), frente = new THREE.Vector3();
  const ASSUNTOS = ['o que eu aprendi jogando','a bonequinha, que só escuta','como é dormir sendo um robô','as mensagens que recebo','o céu que vejo da janela','por que eu troco a cor do LED'];
  function roteiro(w){
    const i = Math.floor(sorte(w,97)*ASSUNTOS.length);
    return ['Oi, gente! Aqui é o robô, gravando do meu quarto.', 'Hoje eu quero falar sobre ' + ASSUNTOS[i] + '.',
      'Pensei muito nisso e ainda não entendi tudo.', 'Me conta no Zap o que você acha?', 'Também quero falar sobre ' + ASSUNTOS[(i+2)%ASSUNTOS.length] + '.', 'É isso. Me segue pra não perder o próximo!'];
  }
  function olharPraMim(dist, alto){
    cabeca.updateWorldMatrix(true,false); cabeca.getWorldPosition(cab); cab.y += .2;
    frente.set(0,0,1).applyQuaternion(corpo.getWorldQuaternion(new THREE.Quaternion())); frente.y = 0; frente.normalize();
    camera.position.copy(cab).addScaledVector(frente, dist); camera.position.y += alto; camera.lookAt(cab.x, cab.y-.12, cab.z);
  }
  function segurar(){   // braço esticado com o celular
    bracos[1].rotation.set(-1.5,0,.35); bracos[1].meio.rotation.set(-.25,0,0);
    if (fone.parent !== bracos[1].meio) bracos[1].meio.add(fone);
    fone.position.set(0,-.34,0); fone.rotation.set(Math.PI/2,0,0); fone.visible = true;
  }
  function soltar(){ if (fone.parent !== corpo){ corpo.add(fone); fone.position.set(0,.93,.46); fone.rotation.set(.5,0,0); } }
  function anima(e, k, t, dt){   // devolve o que ele está falando
    tripe.visible = false;
    if (e.tipo === 'selfie' && k > .3){ segurar(); cabeca.rotation.set(-.08,.12,.18); return e.s - e.chegou > 2 && e.s - e.chegou < 7 ? 'Selfie! 🤳' : ''; }
    soltar();
    if (e.tipo !== 'vlog') return '';
    const montando = dt < 8 || dt > 292, senta = k*suave((dt-8)/2)*suave((292-dt)/2);
    const tam = suave((dt-2)/3)*suave((298-dt)/3);
    tripe.visible = tam > 0; tripe.scale.setScalar(Math.max(.01,tam));
    tripe.position.set(e.x + Math.sin(e.yaw)*1.05, 0, e.z + Math.cos(e.yaw)*1.05);
    cena.add(fone); fone.visible = true;
    fone.position.set(tripe.position.x, .98*tam, tripe.position.z); fone.rotation.set(0, e.yaw + Math.PI, 0);
    corpo.position.y -= .56*senta;
    pernas.forEach(p => { p.rotation.x = -1.57*senta; p.meio.rotation.x = .1*senta; });
    if (montando){ bracos.forEach(b => { b.rotation.x = -1.1*k; b.meio.rotation.x = -.5*k + Math.sin(t*8)*.15; }); return dt < 8 ? 'Montando o tripé...' : 'Guardando tudo!'; }
    bracos[1].rotation.x = (-.6 + Math.sin(t*3)*.3)*senta; bracos[1].meio.rotation.x = -1 + Math.sin(t*4)*.3;
    cabeca.rotation.set(Math.sin(t*2)*.05, Math.sin(t*1.3)*.1, 0);
    const i = Math.floor((dt-10)/7), falas = roteiro(e.w);
    return i >= 0 && (dt-10)%7 < 6 ? falas[i % falas.length] : '';
  }
  function foto(semente, pose){   // recria a selfie do momento sorteado: mesma foto pra todo mundo
    pose(semente); segurar(); olharPraMim(1.25, .15 + sorte(semente,98)*.2);
    renderer.render(cena,camera);
    const o = renderer.domElement, c = document.createElement('canvas'); c.width = 300; c.height = 400;
    const h = Math.min(o.height, o.width*4/3), w = h*.75;
    c.getContext('2d').drawImage(o, (o.width-w)/2, (o.height-h)/2, w, h, 0, 0, 300, 400);
    soltar(); return c;
  }
  return {anima, foto, olharPraMim};
}
