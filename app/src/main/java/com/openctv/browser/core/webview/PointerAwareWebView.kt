package com.openctv.browser.core.webview

import android.content.Context
import android.graphics.Rect
import android.os.SystemClock
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.PointerIcon
import android.view.View
import android.webkit.WebView
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.openctv.browser.core.zoom.PageZoom
import kotlin.math.roundToInt

/** Ce que la page affiche sous le pointeur, d'après l'icône de curseur qu'elle demande (`cursor: pointer`, `text`…). */
enum class PointerKind { Default, Clickable, Text }

/**
 * `WebView` qui remonte le type de curseur demandé par la page. Chromium applique `cursor:` du CSS en
 * appelant `View.setPointerIcon` sur sa vue conteneur, à chaque événement de survol souris : c'est le seul
 * signal « lien / bouton / champ texte » disponible sans JavaScript injecté. Créée uniquement par
 * [LockedWebViewFactory], qui garde la configuration de la WebView.
 *
 * **Détection best-effort, échec silencieux.** L'icône reçue est comparée aux icônes système `HAND` et
 * `TEXT` (`PointerIcon.equals` compare le type des icônes système). Tout ce qui ne correspond pas — moteur
 * qui n'appelle pas `setPointerIcon`, icône personnalisée (`cursor: url(…)`), type inattendu — donne
 * [PointerKind.Default] : le pointeur garde sa forme de repos. Rien d'autre n'en dépend : le clic part
 * toujours au point visé, quel que soit [pointerKind]. Aucune exception possible sur ce chemin.
 */
class PointerAwareWebView(context: Context) : WebView(context) {
    // Lues comme `null` si le constructeur parent appelle déjà `setPointerIcon` (champs pas encore initialisés) :
    // la comparaison échoue alors simplement vers `Default`.
    private val handIcon: PointerIcon? = PointerIcon.getSystemIcon(context, PointerIcon.TYPE_HAND)
    private val textIcon: PointerIcon? = PointerIcon.getSystemIcon(context, PointerIcon.TYPE_TEXT)
    private val verticalTextIcon: PointerIcon? = PointerIcon.getSystemIcon(context, PointerIcon.TYPE_VERTICAL_TEXT)

    /**
     * Échelle à laquelle la page est affichée par rapport à sa mise en page (`1` à 100 %, `0,5` à 50 % : la vue est
     * deux fois plus grande que ce qu'on voit, cf. [pageZoomLayout]). Seul [applyPageZoom] la change, en même temps
     * que l'échelle de la vue ; [toViewCoordinate] et [scrollByOnScreen] sont les seules conversions écran → vue.
     */
    private var pageScale: Float = 1f

    /** Dernier type demandé par la page. */
    var pointerKind: PointerKind = PointerKind.Default
        private set

    /** Appelé sur le thread UI quand [pointerKind] change. */
    var onPointerKindChanged: ((PointerKind) -> Unit)? = null

    /**
     * Le moteur de rendu de la page est mort : cette vue est inutilisable et l'écran la remplace à la composition
     * suivante. D'ici là (un cadre au premier plan, jusqu'au retour de l'app hors écran), plus rien ne doit lui être
     * demandé : ni commande, ni touche, ni curseur, ni focus.
     */
    var isRendererGone: Boolean = false
        private set

    /** Appelé par [SecureWebViewClient]. Le clavier ouvert sur un champ de la page se ferme avec elle. */
    internal fun onRendererGone() {
        isRendererGone = true
        hideSoftKeyboard()
    }

    /** Appelé après chaque arrêt du chargement, d'où qu'il vienne : le moteur n'annonce pas l'abandon de la page demandée. */
    internal var onLoadingStopped: (() -> Unit)? = null

    override fun stopLoading() {
        super.stopLoading()
        onLoadingStopped?.invoke()
    }

    override fun canGoBack(): Boolean = !isRendererGone && super.canGoBack()

    /** Android aussi propose le focus à la page (sortie du plein écran vidéo) : jamais à une page morte. */
    override fun requestFocus(direction: Int, previouslyFocusedRect: Rect?): Boolean =
        !isRendererGone && super.requestFocus(direction, previouslyFocusedRect)

    /**
     * Envoie [command] à la vidéo de la page (plein écran ou non). Script ponctuel et constant ([MediaCommand]), sans état ni
     * interface exposée à la page. [onNoVideo] : le script n'a trouvé aucune vidéo à sa portée, seule chose lue de son résultat.
     */
    fun runMediaCommand(command: MediaCommand, onNoVideo: () -> Unit = {}) {
        if (isRendererGone) return
        evaluateJavascript(command.script) { result -> if (!MediaCommand.isVideoReached(result)) onNoVideo() }
    }

    /**
     * L'app n'est plus affichée. `onPause()` ne suffit pas : le son continuerait par-dessus une autre application, et les
     * minuteurs de la page (réseau, publicités) aussi. La vidéo ne repart pas seule au retour : Lecture la relance.
     * Les minuteurs sont suspendus pour **tout le processus** : [onAppShown] doit toujours suivre, même sur une vue morte.
     */
    fun onAppHidden() {
        if (!isRendererGone) {
            evaluateJavascript(PauseAllMediaScript, null)
            setMuted(true)
        }
        pauseTimers()
    }

    fun onAppShown() {
        resumeTimers()
        if (!isRendererGone) setMuted(false)
    }

    private fun setMuted(isMuted: Boolean) {
        if (WebViewFeature.isFeatureSupported(WebViewFeature.MUTE_AUDIO)) WebViewCompat.setAudioMuted(this, isMuted)
    }

    /**
     * Réduit la vue au facteur de [zoom] (pivot en haut à gauche), à placer avec le même [zoom] que
     * [pageZoomLayout]. Les transformations d'une vue sont connues de son parent (rectangle visible, entrées) : la
     * page n'est rastérisée que là où elle est vue. À 100 %, la vue revient à son état sans zoom (échelle 1, pivot
     * par défaut). Ne recharge pas la page.
     */
    fun applyPageZoom(zoom: PageZoom) {
        val factor = zoom.factor
        pageScale = factor
        if (zoom == PageZoom.Full) {
            scaleX = 1f
            scaleY = 1f
            resetPivot()
        } else {
            pivotX = 0f
            pivotY = 0f
            scaleX = factor
            scaleY = factor
        }
    }

    /** Coordonnée [onScreen] (pixels de l'écran, depuis le coin haut gauche de la page) dans la vue agrandie par le zoom. */
    fun toViewCoordinate(onScreen: Float): Float = onScreen / pageScale

    private val innerScroll = InnerScroll()

    /** Dernier survol reçu, en pixels de l'écran (le zoom peut changer entre-temps) ; `null` : pas encore, on vise le centre. */
    private var pointerX: Float? = null
    private var pointerY: Float? = null

    /** Hauteur visée en faisant descendre la zone interne, en pixels de l'écran : la même la fera remonter. */
    private var lastDownAimY: Float? = null

    /** La page, ou la zone interne qu'on a fait descendre ([InnerScroll]), peut encore remonter. */
    val canScrollUp: Boolean
        get() = (canScrollVertically(-1) && !innerScroll.isPageLocked) || innerScroll.canScrollUp(scrollY)

    /**
     * Un pas de défilement au bord de l'écran, de ([dx], [dy]) pixels de l'écran : la vue, agrandie par le zoom de la page,
     * défile d'autant de fois plus. La page d'abord ; dans un sens où elle ne défile pas ou plus, la zone interne sous le
     * pointeur ([InnerScroll]).
     */
    fun scrollByOnScreen(dx: Int, dy: Int) {
        val now = SystemClock.uptimeMillis()
        val isPageMovingX = dx != 0 && canScrollHorizontally(dx)
        val isPageMovingY = dy != 0 && innerScroll.goesToPage(canScrollVertically(dy), scrollY, now)
        val pageDx = if (isPageMovingX) dx else 0
        val pageDy = if (isPageMovingY) dy else 0
        if (isPageMovingX || isPageMovingY) scrollBy(toViewPixels(pageDx), toViewPixels(pageDy))
        if (dx != pageDx || dy != pageDy) scrollUnderPointer(dx - pageDx, dy - pageDy, now)
    }

    /**
     * Défile d'un écran vers [direction] : un écran = la hauteur affichée (la vue est plus haute que l'écran sous zoom).
     * À la molette, donc comme sur un ordinateur : la zone sous le pointeur, sinon la page.
     */
    fun scrollOneScreen(direction: ScrollDirection) {
        val visibleHeightOnScreen = (height * pageScale).roundToInt()
        scrollUnderPointer(0, pageScrollPixels(visibleHeightOnScreen, direction), SystemClock.uptimeMillis())
    }

    /** Molette de ([dx], [dy]) pixels de l'écran au point du pointeur. */
    private fun scrollUnderPointer(dx: Int, dy: Int, now: Long) {
        val x = pointerX?.let(::toViewCoordinate) ?: (width / 2f)
        val y = pointerY?.let(::toViewCoordinate) ?: (height / 2f)
        val shift = AIM_SHIFT_DP * resources.displayMetrics.density
        val isGoingBackUp = dy < 0 && innerScroll.canScrollUp(scrollY)
        val aimY = lastDownAimY?.takeIf { isGoingBackUp }?.let(::toViewCoordinate) ?: InnerScroll.aim(y, height)
        if (dy > 0) lastDownAimY = aimY * pageScale
        if (dy != 0) innerScroll.onWheelSent(toViewPixels(dy), scrollY, now)
        sendWheel(
            x = if (dx != 0) InnerScroll.aim(x, width) else InnerScroll.aimAcross(x, width, shift, now),
            y = if (dy != 0) aimY else InnerScroll.aimAcross(y, height, shift, now),
            dx = dx / pageScale,
            dy = dy / pageScale,
        )
    }

    private fun toViewPixels(onScreen: Int): Int = (onScreen / pageScale).roundToInt()

    /** Nouvelle page dans cette vue ([SecureWebViewClient]) : ses zones internes n'ont pas encore défilé. */
    internal fun onNewPage() {
        innerScroll.reset()
        lastDownAimY = null
    }

    override fun dispatchGenericMotionEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_HOVER_MOVE) {
            pointerX = event.x * pageScale
            pointerY = event.y * pageScale
        }
        return super.dispatchGenericMotionEvent(event)
    }

    /**
     * Appelé par le moteur quand la page défile vraiment, et quand il n'a rien trouvé à faire défiler : la page est alors
     * déjà au bout, ou verrouillée.
     */
    override fun overScrollBy(
        deltaX: Int, deltaY: Int, scrollX: Int, scrollY: Int, scrollRangeX: Int, scrollRangeY: Int,
        maxOverScrollX: Int, maxOverScrollY: Int, isTouchEvent: Boolean,
    ): Boolean {
        val isPageAtTheEnd = if (deltaY < 0) scrollY <= 0 else scrollY >= scrollRangeY
        if (isPageAtTheEnd || innerScroll.isPageLocked) innerScroll.onEndReached(deltaY, SystemClock.uptimeMillis())
        return super.overScrollBy(
            deltaX, deltaY, scrollX, scrollY, scrollRangeX, scrollRangeY, maxOverScrollX, maxOverScrollY, isTouchEvent,
        )
    }

    /**
     * La page ne rend jamais le focus d'elle-même : seule l'application le déplace (`requestFocus` explicite vers la
     * barre, une surcouche, l'écran d'erreur). Tab après le dernier élément de la page (Maj+Tab avant le premier)
     * fait demander au moteur la vue voisine (`takeFocus` → `focusSearch`) ; une flèche que la page ne consomme pas
     * (début d'un champ de saisie) aussi. Répondre la WebView elle-même garde le focus Android ici : le focus de la
     * page repart du début au Tab suivant, et la barre, non focalisable en mode page, n'est jamais atteinte par surprise.
     */
    override fun focusSearch(direction: Int): View {
        val reinjectBackwards = focusWrap.onEngineTookFocus(SystemClock.uptimeMillis())
        // Tab au-delà du dernier élément : on boucle au premier, après le retour du moteur (pas dans son rappel).
        if (reinjectBackwards != null) post { reinjectElementTab(reinjectBackwards) }
        return this
    }

    private val focusWrap = FocusWrap()

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        focusWrap.onKeyDispatched(isTab = event.keyCode == KeyEvent.KEYCODE_TAB)
        return super.dispatchKeyEvent(event)
    }

    /**
     * Réinjection du bouclage, au tour suivant de la boucle : rien si la vue a été retirée (écran quitté, WebView
     * détruite) ou si elle n'a plus le focus (barre, surcouche ouvertes entre-temps) : la page ne reçoit une touche
     * que tant qu'elle est l'élément actif.
     */
    private fun reinjectElementTab(isBackwards: Boolean) {
        val isStillThePage = isAttachedToWindow && hasFocus() && !isRendererGone
        if (isStillThePage) sendElementTab(isBackwards, isUserPress = false)
    }

    /**
     * Tab ou Maj+Tab du mode éléments. Un appui de l'utilisateur ([isUserPress]) arme le bouclage de fin de page
     * ([FocusWrap]) ; la réinjection qui en découle ne l'arme pas.
     */
    fun sendElementTab(isBackwards: Boolean, isUserPress: Boolean = true) {
        if (isUserPress) focusWrap.armed(isBackwards, SystemClock.uptimeMillis())
        if (isBackwards) sendShiftTab() else sendTab()
    }

    override fun setPointerIcon(pointerIcon: PointerIcon?) {
        super.setPointerIcon(pointerIcon)
        val kind = kindOf(pointerIcon)
        if (kind == pointerKind) return
        pointerKind = kind
        onPointerKindChanged?.invoke(kind)
    }

    private fun kindOf(icon: PointerIcon?): PointerKind = when {
        icon == null -> PointerKind.Default
        icon == handIcon -> PointerKind.Clickable
        icon == textIcon || icon == verticalTextIcon -> PointerKind.Text
        else -> PointerKind.Default
    }

    private companion object {
        /** Au-delà des 10 px CSS en deçà desquels Chromium garde la molette sur la même zone. */
        const val AIM_SHIFT_DP = 14f
    }
}
