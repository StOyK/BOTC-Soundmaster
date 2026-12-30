# BOTC Soundmaster

Régie sonore minimaliste pour Blood on the Clocktower, construite avec Kotlin, Compose et Media3.

## Accueil

La page d’accueil présente Soundbox, Journée, Soir et Nuit autour de Play/Pause. Les icônes n’ont ni bulle ni libellé. Un glissement vertical règle le volume de l’ambiance associée ; les transitions courtes restent toujours à 100 %. Le bloc BOTC SOUNDMASTER et le nom du thème changent de thème par balayage horizontal. Un appui long sur Jour ou Nuit ouvre le gestionnaire audio.

Jour ouvre le menu plein écran du minuteur. Au démarrage, l’application joue « Réveil » (anciennement Coq), puis une ambiance aléatoire du thème actif avec un fade-in de 3 secondes. À l’échéance, l’ambiance s’estompe et « Rassemblement » (anciennement Cloches) est joué une fois. Soir lance ou arrête le décompte sonore de 10 secondes à plein volume. Nuit conserve sa séquence de transition puis d’ambiance.

Les ambiances de Nuit et de Jour bouclent ; leurs volumes sont mémorisés (75 % pour Jour, 100 % pour Nuit). Chaque bouton Soundbox commence à 75 %. Le fondu de sortie dure 500 ms. La lecture continue lorsque l’application passe en arrière-plan ou que l’écran se verrouille ; la notification média et l’écran verrouillé proposent les commandes de lecture.

## Thèmes et répertoire audio

Les cinq thèmes intégrés sont Médiéval, Noir, Mystique, Antique et Occulte. Le nom du thème utilise sa police dédiée : Unifraktur Cook, Special Elite, Cormorant Garamond, Forum et Grenze Gotisch, dans cet ordre. Le Soundbox, le décompte de 10 secondes et les transitions courtes restent communs à tous les thèmes. Chaque thème possède ses pools d’ambiances longues pour Jour et Nuit. Le gestionnaire audio permet de choisir le pool à modifier. Ajouter ou retirer un fichier dans un pool n’affecte pas les autres thèmes.

Les bibliothèques précédentes sont migrées automatiquement : les anciennes ambiances sont reprises dans le thème Médiéval et les fichiers de transition restent communs. Les nouvelles ambiances importées sont copiées dans le répertoire privé de l’application `filesDir/audio-library` ; DataStore conserve les pools et les volumes.

À la première ouverture, l’application associe automatiquement Coq à « Réveil » de Jour, Cloche à « Rassemblement » de Jour, Loup à « Coucher » de Nuit, et le fichier de 10 secondes au bouton Soir. Ces samples peuvent être retirés ou remplacés. Les longues ambiances BOTC ne sont pas incluses afin de réduire le poids de l’application : ajoute tes fichiers depuis le gestionnaire audio.

Le cadre circulaire de l’accueil utilise les PNG de `app/src/main/assets/theme-circles/` : `medieval_ring.png`, `noir_ring.png`, `mystique_ring.png`, `antique_ring.png` et `occulte_ring.png`. Le liseré reste le repli si un asset manque.

## Soundbox

Le bouton Soundbox ouvre une grille de boutons personnalisés. Le bouton « Ajouter » demande un nom puis un fichier audio. Chaque son a son propre volume, réglable en glissant verticalement pour ajuster le remplissage liquide. Un appui joue l’effet une seule fois sans interrompre une ambiance en cours ; retoucher le son en cours l’arrête et toucher un autre son le remplace. Le bouton Play/Pause central arrête aussi l’effet Soundbox sans le reprendre au redémarrage de l’ambiance. Un appui long propose la suppression. Toucher le fond de la page revient à l’accueil. Les boutons et leurs volumes sont mémorisés avec DataStore.

Le décompte de 10 secondes est déclenché par l’icône Soir, même sans sample associé. Il se joue à plein volume ; retoucher l’icône pendant la lecture l’arrête et le réinitialise. Son fichier se configure séparément dans le répertoire audio. Le minuteur principal, ouvert par l’icône Jour, permet de choisir une durée de 1 à 20 minutes. Il affiche le temps restant sur l’accueil et joue « Rassemblement » à l’échéance.

## Compiler

Ouvrir le projet dans Android Studio, synchroniser Gradle et lancer la configuration `app`. L’APK debug se trouve dans `app/build/outputs/apk/debug/`.
