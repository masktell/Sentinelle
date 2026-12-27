import assert from "node:assert/strict";
import { test } from "node:test";
import { declencher, heureParis } from "../src/index.js";

function faux(...reponses) {
  const appels = [];
  const demander = async (adresse, options) => {
    appels.push({ adresse, options });
    const r = reponses.shift();
    if (r instanceof Error) throw r;
    return new Response(r === 204 ? null : "détail", { status: r });
  };
  return { appels, demander };
}
const sansAttendre = async () => {};

test("lance le mode normal depuis main", async () => {
  const { appels, demander } = faux(204);
  await declencher("jeton", demander, sansAttendre);
  assert.equal(appels.length, 1);
  assert.match(appels[0].adresse, /masktell\/Sentinelle\/actions\/workflows\/preparateur\.yml\/dispatches$/);
  assert.equal(appels[0].options.method, "POST");
  assert.equal(appels[0].options.headers.Authorization, "Bearer jeton");
  assert.deepEqual(JSON.parse(appels[0].options.body), { ref: "main", inputs: { mode: "normal" } });
});

test("réessaie après une panne passagère", async () => {
  const { appels, demander } = faux(503, new Error("coupure"), 204);
  await declencher("jeton", demander, sansAttendre);
  assert.equal(appels.length, 3);
});

test("abandonne après trois pannes", async () => {
  const { appels, demander } = faux(500, 500, 500, 204);
  await assert.rejects(declencher("jeton", demander, sansAttendre), /500/);
  assert.equal(appels.length, 3);
});

test("un jeton refusé arrête tout de suite", async () => {
  const { appels, demander } = faux(401, 204);
  await assert.rejects(declencher("jeton", demander, sansAttendre), /401/);
  assert.equal(appels.length, 1);
});

test("sans jeton, aucune demande", async () => {
  const { appels, demander } = faux(204);
  await assert.rejects(declencher("", demander, sansAttendre), /GITHUB_JETON/);
  assert.equal(appels.length, 0);
});

test("un seul des deux réveils tombe à 3 h à Paris, chaque jour de l'année", () => {
  for (let jour = Date.UTC(2026, 11, 27); jour < Date.UTC(2028, 0, 1); jour += 86_400_000) {
    const reveils = [1, 2].filter((h) => heureParis(jour + h * 3_600_000) === 3);
    assert.equal(reveils.length, 1, new Date(jour).toISOString());
  }
});
