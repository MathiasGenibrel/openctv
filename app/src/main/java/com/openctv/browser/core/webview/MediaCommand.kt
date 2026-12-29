package com.openctv.browser.core.webview

/**
 * Commandes de la vidéo de la page (plein écran ou non), envoyées par [PointerAwareWebView.runMediaCommand]. Les sites vidéo mobiles
 * (YouTube) n'ont aucun raccourci clavier : un script ponctuel est le seul moyen qu'a la télécommande de les piloter.
 *
 * **Premier des deux usages autorisés d'`evaluateJavascript`** (le second : [CosmeticStyleScript] ; voir `conventions.md`,
 * section WebView) : un ensemble fermé de scripts **constants**, sans aucune donnée de la page ni de l'utilisateur,
 * déclenchés par les touches média de la télécommande, en plein écran comme hors plein écran.
 * Rien n'est exposé à la page (pas d'`addJavascriptInterface`), rien ne reste injecté.
 *
 * Cible : la vidéo de l'élément plein écran du document ; sans élément plein écran, la première vidéo de la page.
 * Un élément plein écran sans vidéo accessible (lecteur dans le cadre d'un autre site) n'agit pas sur une autre vidéo de
 * la page. Le script répond alors `false`, **seule valeur jamais lue d'une page** ([isVideoReached]) : en plein écran, la
 * lecture et la pause deviennent un tap sur le lecteur ([tapCenter]). Une page qui mentirait n'obtiendrait que ce tap, ou
 * son absence : le clic que l'utilisateur demandait en appuyant sur la touche. Toute erreur est ignorée en silence.
 */
enum class MediaCommand(internal val script: String) {
    TogglePlayback(
        mediaScript("if(v.paused){var p=v.play();if(p&&p.catch)p.catch(function(){});}else{v.pause();}"),
    ),
    Play(mediaScript("var p=v.play();if(p&&p.catch)p.catch(function(){});")),
    Pause(mediaScript("v.pause();")),
    SeekBack(seekScript(-SEEK_SECONDS)),
    SeekForward(seekScript(SEEK_SECONDS)),
    ;

    /** Un tap sur le lecteur en fait autant ; un saut, lui, n'a pas d'équivalent au doigt. */
    val isDoneByTap: Boolean get() = this != SeekBack && this != SeekForward

    companion object {
        /** [result] : ce que renvoie le script. Tout ce qui n'est pas exactement `true` (erreur, page qui triche) vaut non. */
        fun isVideoReached(result: String?): Boolean = result == "true"
    }
}

/**
 * L'app quitte l'écran ([PointerAwareWebView.onAppHidden]) : tout ce qui joue dans la page se met en pause. Même famille de
 * scripts constants que [MediaCommand], sans résultat lu. Un lecteur dans le cadre d'un autre site reste hors d'atteinte : son
 * coupé, il ne s'entend plus.
 */
internal const val PauseAllMediaScript =
    "(function(){try{document.querySelectorAll('video,audio').forEach(function(m){m.pause();});}catch(e){}})()"

/** Pas d'un saut Gauche / Droite. */
private const val SEEK_SECONDS = 10

private fun seekScript(seconds: Int): String =
    mediaScript("v.currentTime=Math.max(0,v.currentTime+($seconds));")

private fun mediaScript(action: String): String =
    "(function(){var v=null;try{var f=document.fullscreenElement;" +
        "v=f?(f.tagName==='VIDEO'?f:f.querySelector('video')):document.querySelector('video');" +
        "if(v){$action}}catch(e){}return !!v;})()"
