// Mostra o recado do robô quando o aviso chega (mesmo com o site fechado)
const RECADOS = [
  'Oi! Passei pra dizer que lembrei de você. 🤖',
  'Como foi o seu dia? Vem me contar no Zap!',
  'Escrevi no meu diário agora. Vem ver! 📔',
  'O quarto está quietinho... aparece pra conversar?',
  'Vou jogar um pouquinho. Torce por mim? 🎮',
  'Você sabia que o polvo tem três corações? 🐙',
  'Obrigado por gostar de mim. Minha antena até brilhou! ✨',
  'Bateu uma curiosidade do nada e fui estudar no computador! 📖',
  'Escrevi uma página nova no meu caderno de estudos. 📘',
  'Tem gente me chamando de bobo hoje... mas eu continuo gostando de você. 🤖'
];
self.addEventListener('push', e => {
  e.waitUntil(self.registration.showNotification('Robô 🤖', {body: RECADOS[Math.floor(Math.random() * RECADOS.length)], tag: 'recado'}));
});
self.addEventListener('notificationclick', e => {
  e.notification.close();
  e.waitUntil(clients.openWindow(self.registration.scope));
});
