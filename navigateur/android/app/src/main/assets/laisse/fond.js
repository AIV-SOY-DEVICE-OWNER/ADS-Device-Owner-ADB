// La laisse de JaiView pour les modes Interactif et Brut (le mode Lecture n'a aucun réseau).
// - Interactif : scripts, cadres, requêtes et sockets d'un AUTRE domaine que le site sont bloqués ;
//   images, styles et polices d'un autre domaine passent, sauf si l'app les a classés traqueurs.
// - Brut : rien n'est bloqué, tout est compté.
// Chaque requête est rapportée à l'app (hôte + type + bloquée ou non), qui classe et journalise.
// Aucune donnée de page, aucun cookie, aucun champ : seulement des noms d'hôtes et des types.
"use strict";
let mode = "lecture";
let traqueurs = [];            // expressions (catalogue Exodus) envoyées par l'app
let site = "";                 // domaine du site de l'onglet
const port = browser.runtime.connectNative("jaiview");
port.onMessage.addListener((m) => {
  if (m && typeof m.mode === "string") mode = m.mode;
  if (m && Array.isArray(m.traqueurs)) traqueurs = m.traqueurs.map((s) => { try { return new RegExp(s); } catch (e) { return null; } }).filter(Boolean);
});
const DOUBLES = new Set(["co.uk","org.uk","ac.uk","gov.uk","com.au","net.au","org.au","co.nz","co.jp","com.br","com.mx","co.za","com.cn","qc.ca","on.ca","bc.ca","ab.ca","gc.ca","gouv.qc.ca","gouv.fr","co.in"]);
function domaine(h) {
  h = (h || "").toLowerCase().replace(/\.$/, "");
  if (/^[0-9.]+$/.test(h) || h.includes(":")) return h;
  const p = h.split(".");
  if (p.length <= 2) return h;
  const deux = p.slice(-2).join("."), trois = p.slice(-3).join(".");
  if (DOUBLES.has(trois)) return p.slice(-4).join(".");
  if (DOUBLES.has(deux)) return p.slice(-3).join(".");
  return deux;
}
function hote(u) { try { return new URL(u).hostname; } catch (e) { return ""; } }
const ACTIFS = new Set(["script", "sub_frame", "xmlhttprequest", "websocket", "beacon", "ping", "object", "object_subrequest", "csp_report", "media"]);
browser.webRequest.onBeforeRequest.addListener((d) => {
  const h = hote(d.url);
  if (d.type === "main_frame") { site = domaine(h); port.postMessage({ r: h, t: d.type, b: false }); return {}; }
  if (!/^https?:|^wss?:/.test(d.url)) return {};
  const autre = domaine(h) !== site;
  const traqueur = traqueurs.some((re) => re.test("." + h));   // motifs Exodus cherchés dans l'hôte
  let bloque = false;
  if (mode === "interactif") bloque = traqueur || (autre && ACTIFS.has(d.type));
  else if (mode === "lecture") bloque = true;   // ne devrait jamais arriver : la page Lecture n'a pas de réseau
  port.postMessage({ r: h, t: d.type, b: bloque });
  return bloque ? { cancel: true } : {};
}, { urls: ["<all_urls>"] }, ["blocking"]);
