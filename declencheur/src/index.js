// Lance le préparateur sur GitHub, en mode normal, une fois par nuit.
const ADRESSE = "https://api.github.com/repos/masktell/Sentinelle/actions/workflows/preparateur.yml/dispatches";
const ESSAIS = 3;
const PAUSE = 10_000; // millisecondes entre deux essais

const patienter = (ms) => new Promise((fini) => setTimeout(fini, ms));

export async function declencher(jeton, demander = fetch, attendre = patienter) {
  if (!jeton) throw new Error("Le secret GITHUB_JETON manque.");
  for (let essai = 1; ; essai++) {
    let probleme;
    let definitif = false;
    try {
      const reponse = await demander(ADRESSE, {
        method: "POST",
        headers: {
          Accept: "application/vnd.github+json",
          Authorization: `Bearer ${jeton}`,
          "User-Agent": "declencheur",
        },
        body: JSON.stringify({ ref: "main", inputs: { mode: "normal" } }),
      });
      if (reponse.ok) return;
      probleme = `GitHub a répondu ${reponse.status} : ${(await reponse.text()).slice(0, 300)}`;
      definitif = reponse.status < 500 && reponse.status !== 429; // jeton expiré ou refusé : insister ne sert à rien
    } catch (e) {
      probleme = `GitHub injoignable : ${e.message}`;
    }
    if (definitif || essai >= ESSAIS) throw new Error(probleme);
    await attendre(PAUSE);
  }
}

export function heureParis(instant) {
  return Number(new Intl.DateTimeFormat("en-GB", { timeZone: "Europe/Paris", hour: "2-digit", hourCycle: "h23" }).format(instant));
}

export default {
  async scheduled(evenement, env) {
    if (heureParis(evenement.scheduledTime) !== Number(env.HEURE)) return;
    await declencher(env.GITHUB_JETON);
    console.log("Préparateur lancé.");
  },
};
