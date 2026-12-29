package com.openctv.browser.core.designsystem

/**
 * Le focus ne se perd jamais : après le retrait de l'élément [removed] d'une liste qui en compte maintenant [newSize], rang de
 * celui à focaliser, qui a pris sa place, sinon le précédent. `null` si la liste est vide : à l'écran de choisir ailleurs.
 */
fun indexAfterRemoval(removed: Int, newSize: Int): Int? =
    if (newSize == 0) null else removed.coerceIn(0, newSize - 1)
