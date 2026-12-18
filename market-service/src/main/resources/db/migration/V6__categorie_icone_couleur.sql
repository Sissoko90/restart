-- Icône et couleur sur une catégorie.
--
-- La vitrine affiche les rayons sous forme de tuiles, chacune avec une icône et
-- une teinte. Jusqu'ici ces deux attributs vivaient dans un tableau statique du
-- frontend : la vitrine ne pouvait donc pas être pilotée par les catégories que
-- l'admin publie réellement. On les porte désormais sur la catégorie, pour que
-- l'admin décide du visuel et que la vitrine le lise.
--
-- Les deux colonnes sont NULLABLES : une catégorie sans icône/couleur retombe
-- sur un rendu générique côté frontend (pas d'icône inventée).
--
-- `icone`  : nom d'une icône lucide-react (ex. « Smartphone », « Shirt »).
-- `couleur`: jeton de teinte de la charte (ex. « ocean », « gold », « teal »).

ALTER TABLE categorie
    ADD COLUMN icone   varchar(40),
    ADD COLUMN couleur varchar(20);
