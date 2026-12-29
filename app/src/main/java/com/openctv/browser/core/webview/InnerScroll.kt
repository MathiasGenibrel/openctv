package com.openctv.browser.core.webview

/**
 * Défilement d'une zone interne de la page (application web à hauteur d'écran, fenêtre modale, menu long), où
 * `View.scrollBy` ne peut rien : la zone défile à la molette ([sendWheel]), sans JavaScript. Le moteur ne dit ni si la page
 * est verrouillée, ni si une zone peut encore remonter ; cette classe le déduit de ce qui lui a été envoyé.
 *
 * - **Page verrouillée** ([goesToPage]) : derrière une fenêtre modale (`body { overflow: hidden }`), la page annonce qu'elle
 *   peut défiler, puis le moteur la remet aussitôt à sa place.
 * - **Zone à remonter** ([canScrollUp]) : descendue de n pixels, elle peut remonter de n pixels. Le moteur signale
 *   ([onEndReached]) que plus rien ne défile ; une page qui bloque ce signal (`overscroll-behavior`) ne fausse le compte que
 *   des pixels envoyés une fois la zone tout en bas. Sans cette mémoire, « Haut » maintenu ouvrirait la barre d'adresse au
 *   lieu de remonter la zone.
 *
 * Kotlin pur, sur le thread principal. Distances et positions en pixels de la vue, instants en millisecondes.
 */
internal class InnerScroll {
    private var lastStepAt = Never
    private var attemptedFrom: Int? = null
    private var refusals = 0

    private var scrolledDown = 0
    private var pending = 0
    private var pendingFrom = 0
    private var bottomSignalAt = Never

    /** La page refuse de défiler depuis le début de cet appui. */
    val isPageLocked: Boolean get() = refusals >= MaxRefusals

    /**
     * Un pas d'un appui maintenu : `true` s'il revient à la page, `false` à la zone interne. [canPageScroll] : ce que la page
     * annonce ; [pageY] : sa position. Revenue [MaxRefusals] fois à la position d'avant le pas, elle est verrouillée jusqu'à
     * la fin de l'appui.
     */
    fun goesToPage(canPageScroll: Boolean, pageY: Int, now: Long): Boolean {
        val isNewPress = lastStepAt == Never || now - lastStepAt > PressGapMs
        lastStepAt = now
        if (isNewPress) forgetAttempts()
        if (!canPageScroll) return false
        val isBackInPlace = attemptedFrom == pageY
        refusals = if (isBackInPlace) refusals + 1 else 0
        attemptedFrom = pageY
        return !isPageLocked
    }

    /** [dy] pixels envoyés à la molette (positif : vers le bas), la page étant en [pageY]. */
    fun onWheelSent(dy: Int, pageY: Int, now: Long) {
        settle(pageY)
        val isAtBottom = bottomSignalAt != Never && now - bottomSignalAt < BottomSignalMs
        val isLost = dy > 0 && isAtBottom
        if (isLost) return
        pending = dy
        pendingFrom = pageY
    }

    /** La zone interne peut encore remonter, la page étant en [pageY]. */
    fun canScrollUp(pageY: Int): Boolean {
        settle(pageY)
        return scrolledDown > 0
    }

    /** Le moteur n'a rien trouvé à faire défiler dans le sens de [deltaY] (négatif : vers le haut). */
    fun onEndReached(deltaY: Int, now: Long) {
        if (deltaY == 0) return
        pending = 0
        if (deltaY > 0) bottomSignalAt = now else scrolledDown = 0
    }

    /** Nouvelle page : ses zones partent du haut. */
    fun reset() {
        forgetAttempts()
        lastStepAt = Never
        scrolledDown = 0
        pending = 0
        bottomSignalAt = Never
    }

    /** Le dernier envoi, moins ce que la page en a pris pour elle : seul le reste a fait défiler une zone interne. */
    private fun settle(pageY: Int) {
        val pageMove = pageY - pendingFrom
        val takenByPage = if (pending > 0) pageMove.coerceIn(0, pending) else pageMove.coerceIn(pending, 0)
        scrolledDown = (scrolledDown + pending - takenByPage).coerceAtLeast(0)
        pending = 0
    }

    private fun forgetAttempts() {
        attemptedFrom = null
        refusals = 0
    }

    companion object {
        private const val Never = Long.MIN_VALUE
        private const val MaxRefusals = 3
        private const val PressGapMs = 300L
        private const val BottomSignalMs = 700L
        private const val AimMargin = 0.25f
        private const val AimShiftPeriodMs = 200L

        /**
         * Où viser, sur l'axe du défilement, pour une vue de longueur [size] : là où est le [pointer], ramené dans la moitié
         * centrale. Le défilement au bord se fait pointeur collé au bord, souvent sur un en-tête ou un pied de page fixes.
         */
        fun aim(pointer: Float, size: Int): Float = pointer.coerceIn(size * AimMargin, size * (1 - AimMargin))

        /**
         * Où viser sur l'autre axe : au [pointer], décalé de [shift] vers le centre une période sur deux. Chromium garde la
         * molette sur la même zone tant que le point ne bouge pas : sans ce décalage, un appui continu n'atteint jamais le
         * signal de fin de course.
         */
        fun aimAcross(pointer: Float, size: Int, shift: Float, now: Long): Float {
            val isShifted = (now / AimShiftPeriodMs) % 2L == 1L
            if (!isShifted) return pointer
            return if (pointer < size / 2f) pointer + shift else pointer - shift
        }
    }
}
