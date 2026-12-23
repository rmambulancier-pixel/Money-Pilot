#!/usr/bin/env python3
"""Contrôle un APK de production : chaque classe créée par son nom doit avoir gardé son constructeur.

La réduction de code (R8) retire ce que rien n'appelle. Une classe citée seulement dans le manifeste peut y perdre son
constructeur : l'app s'installe, les tests passent, et la fonction tombe en panne sur le téléphone.
Usage : scripts/verifier-apk.py <apk>. Les outils Android sont cherchés dans $ANDROID_HOME.
"""
import glob, os, re, subprocess, sys, tempfile, zipfile

COMPOSANTS = {"application", "activity", "service", "receiver", "provider"}
VIDE = "()V"
# Créées par leur nom sans figurer au manifeste : bases Room, tâches de fond.
AUTRES = {
    "app.moneypilot.data.db.AppDatabase_Impl": VIDE,
    "androidx.work.impl.WorkDatabase_Impl": VIDE,
    "androidx.work.OverwritingInputMerger": VIDE,
    "app.moneypilot.data.bank.CheckWorker": "(Landroid/content/Context;Landroidx/work/WorkerParameters;)V",
}


def outil(nom):
    trouves = glob.glob(os.path.join(os.environ.get("ANDROID_HOME", ""), "build-tools", "*", nom))
    if not trouves:
        sys.exit(f"Outil {nom} introuvable : vérifier ANDROID_HOME.")
    return max(trouves, key=lambda p: [int(n) for n in re.findall(r"\d+", p.split(os.sep)[-2])])


def lancer(*commande):
    return subprocess.run(commande, check=True, capture_output=True, text=True, errors="replace").stdout


def attendues(apk):
    """Classes nommées dans le manifeste : composants Android, composants ML Kit et Firebase, démarrage AndroidX."""
    classes, balise, attributs = dict(AUTRES), None, {}

    def retenir():
        nom, valeur = attributs.get("name", ""), attributs.get("value", "")
        if balise in COMPOSANTS and nom:
            classes[nom] = VIDE
        elif balise == "meta-data" and valeur == "com.google.firebase.components.ComponentRegistrar":
            classes[nom.split(":", 1)[1]] = VIDE
        elif balise == "meta-data" and valeur == "androidx.startup":
            classes[nom] = VIDE

    for ligne in lancer(outil("aapt2"), "dump", "xmltree", "--file", "AndroidManifest.xml", apk).splitlines():
        if m := re.match(r"\s*E: (\S+)", ligne):
            retenir()
            balise, attributs = m[1], {}
        elif m := re.match(r'\s*A: http://schemas\.android\.com/apk/res/android:(name|value)\(\w+\)="([^"]*)"', ligne):
            attributs[m[1]] = m[2]
    retenir()
    return classes


def constructeurs(apk):
    trouves = {}
    with tempfile.TemporaryDirectory() as dossier, zipfile.ZipFile(apk) as z:
        for nom in (n for n in z.namelist() if re.fullmatch(r"classes\d*\.dex", n)):
            classe = None
            lignes = iter(lancer(outil("dexdump"), z.extract(nom, dossier)).splitlines())
            for ligne in lignes:
                if m := re.match(r"\s*Class descriptor\s*: 'L(.+);'", ligne):
                    classe = m[1].replace("/", ".")
                    trouves.setdefault(classe, set())
                elif classe and re.match(r"\s*name\s*: '<init>'", ligne):
                    trouves[classe].add(re.search(r"'(.*)'", next(lignes))[1])
    return trouves


def main(apk):
    voulues, presents = attendues(apk), constructeurs(apk)
    defauts = [f"{c} : {'constructeur retiré' if c in presents else 'classe absente'}" for c, s in sorted(voulues.items()) if s not in presents.get(c, ())]
    if defauts:
        sys.exit("::error::Cet APK tomberait en panne sur le téléphone.\n" + "\n".join(defauts))
    print(f"{len(voulues)} classes créées par leur nom, toutes avec leur constructeur.")


if __name__ == "__main__":
    if len(sys.argv) != 2:
        sys.exit(__doc__)
    main(sys.argv[1])
