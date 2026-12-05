// Login JaiView (modes Interactif et Brut seulement, sur la VRAIE page) :
// 1. si la page a un champ mot de passe, on le signale à l'app (aucune valeur, aucun contenu) ;
// 2. si l'app répond (domaine de confiance + empreinte d'Erick), on remplit identifiant et mot
//    de passe dans les champs de CETTE page, puis on oublie les valeurs.
"use strict";
(function () {
  const mdp = document.querySelector("input[type=password]");
  if (!mdp) return;
  const port = browser.runtime.connectNative("jaiview");
  port.postMessage({ connexion: true, hote: location.hostname });
  port.onMessage.addListener((m) => {
    if (!m || typeof m.identifiant !== "string" || typeof m.mdp !== "string") return;
    const champs = Array.from(document.querySelectorAll("input"));
    const iMdp = champs.findIndex((c) => c.type === "password");
    let ident = null;
    for (let i = iMdp - 1; i >= 0; i--) {
      const t = (champs[i].type || "text").toLowerCase();
      if (t === "text" || t === "email" || t === "tel") { ident = champs[i]; break; }
    }
    const poser = (c, v) => {
      const p = Object.getOwnPropertyDescriptor(HTMLInputElement.prototype, "value");
      p.set.call(c, v);
      c.dispatchEvent(new Event("input", { bubbles: true }));
      c.dispatchEvent(new Event("change", { bubbles: true }));
    };
    if (ident) poser(ident, m.identifiant);
    poser(champs[iMdp], m.mdp);
    m.mdp = ""; m.identifiant = "";
  });
})();
