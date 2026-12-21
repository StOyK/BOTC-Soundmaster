# BOTC Soundmaster

Régie sonore minimaliste pour Blood on the Clocktower, construite avec Kotlin, Compose et Media3.

## Accueil

La page d’accueil présente trois commandes circulaires pour Journée, Soir et Nuit, plus Soundbox à la place du bouton Matin. Un appui long sur un moment ouvre le gestionnaire audio. Les niveaux des ambiances sont visibles sous forme de liquide : glisser verticalement sur un bouton règle leur volume indépendamment. Les transitions courtes jouent toujours à 100 % ; le volume de chaque moment ne module que son ambiance longue. Chaque moment lance sa transition puis une ambiance aléatoire.

1. Le son déjà en cours diminue progressivement.
2. Une transition choisie au hasard dans le pool démarre au début et se lit en entier.
3. Une ambiance choisie au hasard dans son pool démarre à un point aléatoire du fichier, puis son volume augmente progressivement pendant 3 secondes.

Les ambiances bouclent et les volumes de chaque moment sont mémorisés. Les niveaux initiaux sont 75 % pour Journée, 25 % pour Soir et 100 % pour Nuit ; chaque bouton Soundbox commence à 75 %. Le fondu de sortie dure 500 ms. La lecture continue lorsque l’application passe en arrière-plan ou que l’écran se verrouille ; la notification média et l’écran verrouillé proposent les commandes de lecture.

## Soundbox

Le bouton Soundbox ouvre une grille de boutons personnalisés. Le bouton « Ajouter » demande un nom puis un fichier audio. Chaque son a son propre volume, réglable en glissant verticalement pour ajuster le remplissage liquide. Un appui joue l’effet une seule fois sans interrompre une ambiance en cours ; retoucher le son en cours l’arrête et toucher un autre son le remplace. Le bouton Play/Pause central arrête aussi l’effet Soundbox sans le reprendre au redémarrage de l’ambiance. Un appui long propose la suppression. Toucher le fond de la page revient à l’accueil. Les boutons et leurs volumes sont mémorisés avec DataStore.

Le décompte de 10 secondes est accessible par l’icône chronomètre sous Soir, même sans sample associé. Il se joue à plein volume ; toucher l’icône pendant la lecture l’arrête et le réinitialise. Son fichier se configure séparément dans le répertoire audio. Le sablier au-dessus de l’en-tête ouvre le minuteur principal : une liste permet de choisir une durée de 1 à 20 minutes, affichée en mm:ss. Toucher à l’extérieur ferme la liste. Le minuteur ne déclenche pas de son à l’échéance.

## Répertoire audio

À la première ouverture, l’application associe automatiquement les sons courts embarqués : Coq pour la transition de Journée, Cloches pour Soir et Loup pour Nuit ; Wilhelm, Éclair, Cœur, Applaudissements, Rire démoniaque, Pouet et Roulement de tambour dans la Soundbox ; et le fichier de décompte sur l’icône 10 s. Les longues ambiances BOTC ne sont plus incluses afin de réduire le poids de l’application : ajoute tes fichiers d’ambiance depuis le gestionnaire audio. Les transitions et effets embarqués apparaissent dans les mêmes gestionnaires que les sons importés et peuvent être retirés.

Un appui long sur Journée, Soir ou Nuit ouvre le gestionnaire. Pour chaque moment, associe :

- plusieurs transitions courtes ;
- plusieurs ambiances longues.

Le bouton « Ajouter » ajoute chaque fichier au pool du moment ; le bouton de suppression retire individuellement un fichier. Les fichiers sélectionnés sont copiés dans le répertoire privé de l’application `filesDir/audio-library`. DataStore conserve les pools et les volumes. Les anciennes bibliothèques à fichier unique sont migrées automatiquement au chargement.

## Compiler

Ouvrir le projet dans Android Studio, synchroniser Gradle et lancer la configuration `app`. L’APK debug se trouve dans `app/build/outputs/apk/debug/`.
