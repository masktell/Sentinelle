import email
import http.client
import io
import json
import traceback
import urllib.error
import urllib.request
from email.policy import HTTP

import pytest

from actualites import pcloud
from actualites.pcloud import DepotPcloud, ErreurDepot

CODE = "kZsecretXYZ"
US = f"https://u.pcloud.link/#page=puplink&code={CODE}"
EUROPE = f"https://e.pcloud.link/#page=puplink&code={CODE}"


class Reponse(io.BytesIO):
    def __init__(self, contenu, status=200):
        super().__init__(contenu if isinstance(contenu, bytes) else json.dumps(contenu).encode())
        self.status = status


@pytest.fixture
def reseau(monkeypatch):
    """Réponses successives (contenu JSON, octets ou exception) ; renvoie la liste des requêtes reçues."""
    requetes, attentes = [], []

    def installer(*reponses):
        reste = list(reponses)

        def faux_urlopen(requete, timeout=None):
            assert timeout
            requetes.append(requete)
            reponse = reste.pop(0)
            if isinstance(reponse, Exception):
                raise reponse
            return reponse if isinstance(reponse, Reponse) else Reponse(reponse)

        monkeypatch.setattr(urllib.request, "urlopen", faux_urlopen)
        return requetes

    monkeypatch.setattr(pcloud.time, "sleep", attentes.append)
    installer.attentes = attentes
    return installer


def http_erreur(code):
    return urllib.error.HTTPError(f"https://api.pcloud.com/?code={CODE}", code, "x", {}, io.BytesIO(b""))


def hotes(requetes):
    return [r.host for r in requetes]


@pytest.mark.parametrize(
    ("lien", "hote"),
    [
        (US, "api.pcloud.com"),
        (EUROPE, "eapi.pcloud.com"),
        (f"https://e1.pcloud.link/#page=puplink&code={CODE}", "eapi.pcloud.com"),
        (f"https://u.pcloud.link/puplink/show?code={CODE}", "api.pcloud.com"),
        (f"https://e.pcloud.link/puplink/show?x=1&code={CODE}", "eapi.pcloud.com"),
        (f"https://my.pcloud.com/#page=puplink&code={CODE}", "api.pcloud.com"),
        (f"https://exemple.pcloud.com/#page=puplink&code={CODE}", "api.pcloud.com"),
        (f"https://e.pcloud.com/#/puplink?code={CODE}", "eapi.pcloud.com"),
        (f"https://u.pcloud.com/#/puplink?x=1&code={CODE}", "api.pcloud.com"),
        (f"  {EUROPE}\n", "eapi.pcloud.com"),
    ],
)
def test_lien_lu_dans_la_requete_ou_le_fragment(reseau, lien, hote):
    requetes = reseau({"result": 0})
    DepotPcloud(lien).deposer("a.json", b"{}")
    (r,) = requetes
    assert r.full_url == f"https://{hote}/uploadtolink?code={CODE}&names=Preparateur&nopartial=1"
    assert r.get_method() == "POST"


def test_un_fichier_en_multipart(reseau):
    requetes = reseau({"result": 0})
    contenu = "{\"a\": \"été\"}\r\n--x".encode()
    DepotPcloud(US).deposer("V1-0123.json", contenu)
    (r,) = requetes
    entete = f"Content-Type: {r.get_header('Content-type')}\r\n\r\n".encode()
    message = email.message_from_bytes(entete + r.data, policy=HTTP)
    (partie,) = message.iter_parts()
    assert partie.get_filename() == "V1-0123.json"
    assert partie.get_content_disposition() == "form-data"
    assert partie.get_payload(decode=True) == contenu


def test_plusieurs_fichiers_par_envoi(reseau, monkeypatch):
    monkeypatch.setattr(pcloud, "TAILLE_ENVOI", 10)
    requetes = reseau({"result": 0}, {"result": 0}, {"result": 0})
    DepotPcloud(US).deposer_lot([("a.json", b"1" * 4), ("b.json", b"2" * 6), ("c.json", b"3" * 20), ("d.json", b"4")])
    envois = []
    for r in requetes:
        entete = f"Content-Type: {r.get_header('Content-type')}\r\n\r\n".encode()
        message = email.message_from_bytes(entete + r.data, policy=HTTP)
        envois.append([(p.get_filename(), len(p.get_payload(decode=True))) for p in message.iter_parts()])
    assert envois == [[("a.json", 4), ("b.json", 6)], [("c.json", 20)], [("d.json", 1)]]
    DepotPcloud(US).deposer_lot([])
    assert len(requetes) == 3


def test_un_dossier_deja_pris_n_empeche_pas_le_depot(reseau):
    refus = b'{\n\t"result": 2004,\n\t"error": "File or folder already exists."\n}'
    requetes = reseau(refus + b'{\n\t"result": 0\n}')
    DepotPcloud(US).deposer("a.json", b"{}")
    assert len(requetes) == 1
    reseau(refus)
    with pytest.raises(ErreurDepot, match="2004"):
        DepotPcloud(US).deposer("a.json", b"{}")


def test_une_reponse_illisible_est_montree_sans_le_code(reseau, caplog):
    reseau(*[f"<html>{CODE} trop de dossiers".encode()] * 3)
    with pytest.raises(ErreurDepot, match="trop de dossiers") as e:
        DepotPcloud(US).deposer("a.json", b"{}")
    assert CODE not in caplog.text + str(e.value)


def test_explication_de_pcloud_au_journal_sans_le_code(reseau, caplog):
    reseau({"result": 2001, "error": f"Invalid name for {CODE}."})
    with pytest.raises(ErreurDepot, match="2001"):
        DepotPcloud(US).deposer("a.json", b"{}")
    assert "Invalid name for ***." in caplog.text
    assert CODE not in caplog.text


@pytest.mark.parametrize("lien", ["", "   ", "bonjour", "https://u.pcloud.link/#page=puplink", "https://[x/?code=abc"])
def test_lien_illisible(lien):
    with pytest.raises(ErreurDepot) as e:
        DepotPcloud(lien)
    assert "lien" in str(e.value)


@pytest.mark.parametrize("nom", ["", "a b.json", "../a.json", 'a".json', "a\r\nb.json"])
def test_nom_de_fichier_dangereux_refuse(reseau, nom):
    requetes = reseau()
    with pytest.raises(ErreurDepot):
        DepotPcloud(US).deposer(nom, b"{}")
    assert not requetes


@pytest.mark.parametrize("inconnu", [2012, 7001])
def test_code_inconnu_essaie_l_autre_hote_puis_le_garde(reseau, inconnu):
    requetes = reseau({"result": inconnu}, {"result": 0}, {"result": 0})
    depot = DepotPcloud(US)
    depot.deposer("a.json", b"{}")
    depot.deposer("b.json", b"{}")
    assert hotes(requetes) == ["api.pcloud.com", "eapi.pcloud.com", "eapi.pcloud.com"]


def test_code_inconnu_des_deux_hotes(reseau):
    requetes = reseau({"result": 2012}, {"result": 7001})
    with pytest.raises(ErreurDepot, match="inconnu"):
        DepotPcloud(EUROPE).deposer("a.json", b"{}")
    assert hotes(requetes) == ["eapi.pcloud.com", "api.pcloud.com"]


PANNES = [
    lambda: urllib.error.URLError(f"code={CODE}"),
    lambda: TimeoutError("lent"),
    lambda: http.client.IncompleteRead(b""),
    lambda: http_erreur(503),
    lambda: {"result": 2041},
    lambda: {"result": 5000},
    lambda: {"result": 5001},
    lambda: b"<html>",
    lambda: b"[]",
]


@pytest.mark.parametrize("panne", PANNES)
def test_nouvel_essai_apres_une_panne(reseau, panne):
    requetes = reseau(panne(), panne(), {"result": 0})
    DepotPcloud(US).deposer("a.json", b"{}")
    assert hotes(requetes) == ["api.pcloud.com"] * 3
    assert len(reseau.attentes) == 2


@pytest.mark.parametrize("panne", PANNES)
def test_abandon_apres_trois_pannes_sans_reveler_le_lien(reseau, panne, caplog):
    requetes = reseau(panne(), panne(), panne())
    with pytest.raises(ErreurDepot) as e:
        DepotPcloud(US).deposer("a.json", b"{}")
    assert len(requetes) == 3
    verifier_discretion(e.value, caplog)


@pytest.mark.parametrize(
    ("code", "message"),
    [(7002, "supprimé"), (7004, "expiré"), (7007, "limite d'espace du lien de dépôt"), (7008, "nombre de fichiers"), (1234, "1234")],
)
def test_refus_definitif_sans_nouvel_essai(reseau, code, message, caplog):
    requetes = reseau({"result": code, "error": f"refus {CODE}"})
    with pytest.raises(ErreurDepot, match=message) as e:
        DepotPcloud(US).deposer("a.json", b"{}")
    assert len(requetes) == 1
    verifier_discretion(e.value, caplog)


@pytest.mark.parametrize("reponse", [http_erreur(403), Reponse({"result": 0}, status=202)])
def test_seul_le_http_200_est_un_succes(reseau, reponse, caplog):
    requetes = reseau(reponse)
    with pytest.raises(ErreurDepot, match="HTTP") as e:
        DepotPcloud(US).deposer("a.json", b"{}")
    assert len(requetes) == 1
    verifier_discretion(e.value, caplog)


def verifier_discretion(erreur, caplog):
    """Ni le message, ni la trace, ni l'exception d'origine ne contiennent le code du lien."""
    assert erreur.__cause__ is None and erreur.__context__ is None
    visible = "".join(traceback.format_exception(erreur)) + repr(erreur) + caplog.text
    assert CODE not in visible and "uploadtolink?" not in visible


def test_le_depot_affiche_ne_revele_pas_le_lien():
    assert CODE not in repr(DepotPcloud(US)) + str(DepotPcloud(US))
