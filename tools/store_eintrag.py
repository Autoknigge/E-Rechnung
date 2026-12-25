"""Aktualisiert den Play-Store-Eintrag (de-DE): Titel, Kurz- und Langbeschreibung, App-Symbol, Funktionsgrafik, Handy-Screenshots.
Quelle: store/Store-Texte.txt, store/icon-512.png, store/feature-1024x500.png, store/screenshots/*.png|jpg.
Benötigt die Umgebungsvariable PLAY_JSON (Dienstkonto) und PACKAGE."""
import glob, json, os, re
from google.oauth2 import service_account
from googleapiclient.discovery import build
from googleapiclient.http import MediaFileUpload

txt = open("store/Store-Texte.txt", encoding="utf-8").read()
def abschnitt(kopf, ende):
    return txt.split(kopf, 1)[1].split(ende, 1)[0].strip()
title = abschnitt("APP-NAME (max. 30 Zeichen)\n", "\n\n")
short = abschnitt("KURZBESCHREIBUNG (max. 80 Zeichen)\n", "\n\n")
full = abschnitt("AUSFÜHRLICHE BESCHREIBUNG (max. 4000 Zeichen)\n", "VERSIONSHINWEISE")
assert len(title) <= 30 and len(short) <= 80 and len(full) <= 4000, (len(title), len(short), len(full))
print("Titel:", title, "| Kurz:", len(short), "Zeichen | Lang:", len(full), "Zeichen")

cred = service_account.Credentials.from_service_account_info(
    json.loads(os.environ["PLAY_JSON"]), scopes=["https://www.googleapis.com/auth/androidpublisher"])
svc = build("androidpublisher", "v3", credentials=cred, cache_discovery=False)
pkg = os.environ["PACKAGE"]
edit = svc.edits().insert(packageName=pkg, body={}).execute()["id"]
lang = "de-DE"
svc.edits().listings().update(packageName=pkg, editId=edit, language=lang,
    body={"language": lang, "title": title, "shortDescription": short, "fullDescription": full}).execute()
def hoch(typ, pfad):
    mt = "image/png" if pfad.lower().endswith(".png") else "image/jpeg"
    svc.edits().images().upload(packageName=pkg, editId=edit, language=lang, imageType=typ,
        media_body=MediaFileUpload(pfad, mimetype=mt)).execute()
for typ, pfad in (("icon", "store/icon-512.png"), ("featureGraphic", "store/feature-1024x500.png")):
    svc.edits().images().deleteall(packageName=pkg, editId=edit, language=lang, imageType=typ).execute()
    hoch(typ, pfad); print("hochgeladen:", typ)
shots = sorted(glob.glob("store/screenshots/*.png") + glob.glob("store/screenshots/*.jpg"))[:8]
if shots:
    svc.edits().images().deleteall(packageName=pkg, editId=edit, language=lang, imageType="phoneScreenshots").execute()
    for p in shots:
        hoch("phoneScreenshots", p); print("Screenshot:", p)
svc.edits().commit(packageName=pkg, editId=edit).execute()
print("Store-Eintrag gespeichert.")
