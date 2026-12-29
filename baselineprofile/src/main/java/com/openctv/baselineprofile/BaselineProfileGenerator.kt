package com.openctv.baselineprofile

import android.view.KeyEvent
import androidx.benchmark.macro.MacrobenchmarkScope
import androidx.benchmark.macro.junit4.BaselineProfileRule
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Rule
import org.junit.Test

/**
 * Génère le Baseline Profile d'OpenCTV à la télécommande (D-pad + OK + Menu + Retour), sur la TV branchée. L'app profilée a son
 * propre identifiant (`app/build.gradle.kts`) : celle de l'utilisateur n'est pas touchée. Procédure : documentation du projet, « Baseline Profile ».
 *
 * - [startup] : démarrage à froid jusqu'à l'accueil, seul à entrer dans le profil de démarrage (ordre des classes du DEX) ;
 * - [journey] : écrans, page, curseur, menu, navigation par éléments, grille de favoris, puis redémarrage avec les listes de
 *   filtres en cache.
 *
 * Les touches sont espacées : l'interface TV anime ses changements de focus, une rafale serait perdue. Le parcours part toujours
 * du haut de l'accueil : son premier élément focalisé dépend des favoris ajoutés au tour précédent.
 */
class BaselineProfileGenerator {
    @get:Rule
    val rule = BaselineProfileRule()

    private val targetPackage: String = requireNotNull(InstrumentationRegistry.getArguments().getString("targetAppId"))

    @Test
    fun startup() = rule.collect(packageName = targetPackage, maxIterations = 5, includeInStartupProfile = true) {
        pressHome()
        startActivityAndWait()
        settle(LONG_WAIT_MS)
    }

    @Test
    fun journey() = rule.collect(
        packageName = targetPackage,
        maxIterations = 2,
        stableIterations = 1,
        includeInStartupProfile = false,
    ) {
        pressHome()
        startActivityAndWait()
        settle(LONG_WAIT_MS)

        // Historique, puis Réglages et un de ses panneaux.
        goToTopOfHome()
        press(KeyEvent.KEYCODE_DPAD_CENTER)
        settle(MEDIUM_WAIT_MS)
        press(KeyEvent.KEYCODE_BACK)
        goToTopOfHome()
        press(KeyEvent.KEYCODE_DPAD_RIGHT)
        press(KeyEvent.KEYCODE_DPAD_CENTER)
        settle(MEDIUM_WAIT_MS)
        repeat(3) { press(KeyEvent.KEYCODE_DPAD_DOWN) }
        press(KeyEvent.KEYCODE_DPAD_CENTER)
        settle(MEDIUM_WAIT_MS)
        press(KeyEvent.KEYCODE_BACK)
        press(KeyEvent.KEYCODE_BACK)

        PAGE_ADDRESSES.forEach { address ->
            openPage(address)
            moveCursor()
            // Favori ajouté ou retiré (étoile), puis navigation par éléments activée ou quittée.
            press(KeyEvent.KEYCODE_MENU)
            press(KeyEvent.KEYCODE_MENU)
            press(KeyEvent.KEYCODE_DPAD_RIGHT)
            press(KeyEvent.KEYCODE_DPAD_CENTER)
            choosePageMenu(stepsDown = NAVIGATION_ITEM)
            repeat(3) { press(KeyEvent.KEYCODE_DPAD_DOWN) }
            press(KeyEvent.KEYCODE_DPAD_UP)
            // Historique par-dessus la page, puis retour à l'accueil par le menu.
            choosePageMenu(stepsDown = HISTORY_ITEM)
            press(KeyEvent.KEYCODE_BACK)
            choosePageMenu(stepsDown = HOME_ITEM)
        }

        // Grille de favoris.
        goToTopOfHome()
        press(KeyEvent.KEYCODE_DPAD_DOWN)
        press(KeyEvent.KEYCODE_DPAD_DOWN)
        repeat(2) { press(KeyEvent.KEYCODE_DPAD_RIGHT) }
        press(KeyEvent.KEYCODE_DPAD_LEFT)

        // Redémarrage : les listes de filtres téléchargées pendant le parcours sont lues en cache et compilées.
        killProcess()
        startActivityAndWait()
        settle(LONG_WAIT_MS)
    }

    private fun MacrobenchmarkScope.goToTopOfHome() = repeat(4) { press(KeyEvent.KEYCODE_DPAD_UP) }

    private fun MacrobenchmarkScope.openPage(address: String) {
        goToTopOfHome()
        press(KeyEvent.KEYCODE_DPAD_DOWN)
        press(KeyEvent.KEYCODE_DPAD_CENTER)
        settle(MEDIUM_WAIT_MS)
        address.forEach { press(keyCodeOf(it)) }
        press(KeyEvent.KEYCODE_ENTER)
        settle(PAGE_LOAD_WAIT_MS)
    }

    private fun MacrobenchmarkScope.moveCursor() {
        val directions = listOf(
            KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_UP,
        )
        directions.forEach { direction -> repeat(CURSOR_STEPS) { press(direction, SHORT_WAIT_MS) } }
        press(KeyEvent.KEYCODE_CHANNEL_DOWN)
        press(KeyEvent.KEYCODE_CHANNEL_UP)
    }

    /** Barre d'outils, bouton Menu (dernier à droite), puis entrée à [stepsDown] lignes du haut. */
    private fun MacrobenchmarkScope.choosePageMenu(stepsDown: Int) {
        // Interface masquée : le premier appui ne fait que la réafficher.
        repeat(2) { press(KeyEvent.KEYCODE_MENU) }
        repeat(TOOLBAR_BUTTONS) { press(KeyEvent.KEYCODE_DPAD_RIGHT) }
        press(KeyEvent.KEYCODE_DPAD_CENTER)
        settle(SCREEN_WAIT_MS)
        repeat(stepsDown) { press(KeyEvent.KEYCODE_DPAD_DOWN) }
        press(KeyEvent.KEYCODE_DPAD_CENTER)
        settle(MEDIUM_WAIT_MS)
    }

    private fun MacrobenchmarkScope.press(keyCode: Int, waitMs: Long = KEY_WAIT_MS) {
        device.pressKeyCode(keyCode)
        Thread.sleep(waitMs)
    }

    private fun MacrobenchmarkScope.settle(waitMs: Long) {
        device.waitForIdle()
        Thread.sleep(waitMs)
    }

    private fun keyCodeOf(char: Char): Int = when (char) {
        '.' -> KeyEvent.KEYCODE_PERIOD
        else -> KeyEvent.keyCodeFromString("KEYCODE_${char.uppercaseChar()}")
    }

    private companion object {
        /** Deux sites en HTTPS : la grille a deux favoris, l'historique deux entrées. */
        val PAGE_ADDRESSES = listOf("example.org", "example.net")

        /** Lignes du menu de la page : bloqueur, favori, zoom, navigation, accueil, historique. */
        const val NAVIGATION_ITEM = 3
        const val HOME_ITEM = 4
        const val HISTORY_ITEM = 5

        const val CURSOR_STEPS = 12
        const val TOOLBAR_BUTTONS = 6
        const val KEY_WAIT_MS = 600L
        const val SHORT_WAIT_MS = 100L
        const val SCREEN_WAIT_MS = 1_000L
        const val MEDIUM_WAIT_MS = 1_800L
        const val LONG_WAIT_MS = 5_000L
        const val PAGE_LOAD_WAIT_MS = 6_000L
    }
}
