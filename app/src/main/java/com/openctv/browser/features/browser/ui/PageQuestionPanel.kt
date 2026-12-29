package com.openctv.browser.features.browser.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.tooling.preview.Devices
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.openctv.browser.R
import com.openctv.browser.core.designsystem.DpadTextField
import com.openctv.browser.core.designsystem.FieldPrivacy
import com.openctv.browser.core.designsystem.OpenCtvButton
import com.openctv.browser.core.designsystem.OpenCtvButtonStyle
import com.openctv.browser.core.designsystem.OpenCtvColors
import com.openctv.browser.core.designsystem.OpenCtvShapes
import com.openctv.browser.core.designsystem.OpenCtvTheme
import com.openctv.browser.core.designsystem.OpeningKeyGuard
import com.openctv.browser.core.designsystem.OverscanSafeArea
import com.openctv.browser.core.designsystem.breakableHost
import com.openctv.browser.core.designsystem.focusTrap
import com.openctv.browser.core.designsystem.ignoresOpeningKey
import com.openctv.browser.core.security.SiteException
import com.openctv.browser.features.browser.domain.PageQuestion

/** Réponses de l'utilisateur, transmises au ViewModel avec la question à laquelle elles répondent. */
internal class PageQuestionActions(
    val onRefuse: () -> Unit,
    val onAllowMedia: (question: PageQuestion.ProtectedMedia, isRemembered: Boolean) -> Unit,
    val onSignIn: (question: PageQuestion.SignIn, user: String, password: String) -> Unit,
)

/**
 * Question de la page en panneau modal au-dessus d'elle, assombrie : elle piège le focus et Retour répond non (décidé par
 * `BrowserLayers`). Elle arrive sans prévenir : le OK encore enfoncé qui l'a provoquée n'y répond pas ([OpeningKeyGuard]).
 */
@Composable
internal fun PageQuestionPanel(question: PageQuestion, actions: PageQuestionActions) {
    // Une question en remplace une autre : focus, champs et garde de la touche repartent de zéro.
    key(question) {
        when (question) {
            is PageQuestion.ProtectedMedia -> ProtectedMediaPanel(question, actions)
            is PageQuestion.SignIn -> SignInPanel(question, actions)
        }
    }
}

/** Focus initial sur « Refuser » : un appui de trop n'autorise rien. */
@Composable
private fun ProtectedMediaPanel(question: PageQuestion.ProtectedMedia, actions: PageQuestionActions) {
    val refuseFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) { refuseFocus.requestFocus() }
    val site = breakableHost(question.site.host)

    QuestionCard(Alignment.Center) {
        Title(stringResource(R.string.page_question_media_title))
        Spacer(Modifier.height(12.dp))
        Body(
            if (question.pageHost == null) {
                stringResource(R.string.page_question_media_text, site)
            } else {
                stringResource(R.string.page_question_media_text_embedded, site, breakableHost(question.pageHost))
            },
        )
        Spacer(Modifier.height(8.dp))
        Body(stringResource(R.string.page_question_media_scope))
        Spacer(Modifier.height(24.dp))
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            OpenCtvButton(onClick = actions.onRefuse, modifier = Modifier.focusRequester(refuseFocus)) {
                Text(stringResource(R.string.page_question_media_refuse))
            }
            OpenCtvButton(onClick = { actions.onAllowMedia(question, false) }, style = OpenCtvButtonStyle.Tonal) {
                Text(stringResource(R.string.page_question_media_allow_once))
            }
            OpenCtvButton(onClick = { actions.onAllowMedia(question, true) }, style = OpenCtvButtonStyle.Tonal) {
                Text(stringResource(R.string.page_question_media_allow_always))
            }
        }
    }
}

/**
 * Focus initial sur le premier champ à remplir. Le panneau est en haut de l'écran : le clavier système en couvre le bas. Ce qui
 * est saisi ne vit que dans cette composition (jamais `rememberSaveable`) et part avec elle.
 */
@Composable
private fun SignInPanel(question: PageQuestion.SignIn, actions: PageQuestionActions) {
    var user by remember { mutableStateOf(TextFieldValue(question.user, TextRange(question.user.length))) }
    var password by remember { mutableStateOf(TextFieldValue()) }
    val userFocus = remember { FocusRequester() }
    val passwordFocus = remember { FocusRequester() }
    val submitFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) { (if (question.user.isEmpty()) userFocus else passwordFocus).requestFocus() }
    val submit = { actions.onSignIn(question, user.text, password.text) }

    QuestionCard(Alignment.TopCenter) {
        Title(stringResource(R.string.page_question_sign_in_title, breakableHost(question.host)))
        Spacer(Modifier.height(8.dp))
        // Le refus remplace l'explication, déjà lue : le panneau ne grandit pas, les champs restent au-dessus du clavier.
        if (question.rejectedCount > 0) {
            Body(stringResource(R.string.page_question_sign_in_rejected), OpenCtvColors.Error)
        } else {
            Body(stringResource(R.string.page_question_sign_in_text))
        }
        if (question.isInClear) {
            Spacer(Modifier.height(8.dp))
            Body(stringResource(R.string.page_question_sign_in_clear), OpenCtvColors.Tertiary)
        }
        FieldLabel(stringResource(R.string.page_question_sign_in_user))
        DpadTextField(
            value = user,
            onValueChange = { user = it },
            onDone = { passwordFocus.requestFocus() },
            modifier = Modifier.focusRequester(userFocus),
            placeholder = stringResource(R.string.page_question_sign_in_field_hint),
            imeAction = ImeAction.Next,
            privacy = FieldPrivacy.Private,
        )
        FieldLabel(stringResource(R.string.page_question_sign_in_password))
        DpadTextField(
            value = password,
            onValueChange = { password = it },
            onDone = submit,
            modifier = Modifier.focusProperties { down = submitFocus }.focusRequester(passwordFocus),
            placeholder = stringResource(R.string.page_question_sign_in_field_hint),
            imeAction = ImeAction.Go,
            privacy = FieldPrivacy.Masked,
        )
        Spacer(Modifier.height(20.dp))
        Row(Modifier.align(Alignment.End), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OpenCtvButton(onClick = actions.onRefuse, style = OpenCtvButtonStyle.Text) {
                Text(stringResource(R.string.page_question_sign_in_cancel))
            }
            OpenCtvButton(onClick = submit, modifier = Modifier.focusRequester(submitFocus)) {
                Text(stringResource(R.string.page_question_sign_in_submit))
            }
        }
    }
}

@Composable
private fun QuestionCard(alignment: Alignment, content: @Composable ColumnScope.() -> Unit) {
    val openingKeyGuard = remember { OpeningKeyGuard() }
    // Clavier resté ouvert sur un champ de la page : il garderait la croix, et le panneau n'en recevrait rien.
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(Unit) { keyboard?.hide() }
    Box(Modifier.fillMaxSize().ignoresOpeningKey(openingKeyGuard).focusTrap()) {
        Box(Modifier.fillMaxSize().background(OpenCtvColors.Scrim.copy(alpha = 0.6f)))
        OverscanSafeArea {
            Box(Modifier.fillMaxSize(), contentAlignment = alignment) {
                Column(
                    modifier = Modifier
                        .width(480.dp)
                        .background(OpenCtvColors.SurfaceContainerHigh, OpenCtvShapes.ExtraLarge)
                        // Hôte très long ou texte agrandi : défile. La marge vient après, l'anneau de focus n'est pas rogné.
                        .verticalScroll(rememberScrollState())
                        .padding(24.dp),
                    content = content,
                )
            }
        }
    }
}

@Composable
private fun Title(text: String) = CardText(text, MaterialTheme.typography.headlineSmall, OpenCtvColors.OnSurface)

@Composable
private fun Body(text: String, color: Color = OpenCtvColors.OnSurfaceVariant) =
    CardText(text, MaterialTheme.typography.bodyMedium, color)

@Composable
private fun FieldLabel(text: String) = CardText(
    text, MaterialTheme.typography.labelLarge, OpenCtvColors.OnSurfaceVariant, Modifier.padding(top = 12.dp, bottom = 6.dp),
)

@Composable
private fun CardText(text: String, style: TextStyle, color: Color, modifier: Modifier = Modifier) =
    Text(text = text, style = style, color = color, modifier = modifier)

private val PreviewActions = PageQuestionActions({}, { _, _ -> }, { _, _, _ -> })

@Preview(device = Devices.TV_1080p)
@Composable
private fun ProtectedMediaPreview() {
    OpenCtvTheme {
        PageQuestionPanel(
            PageQuestion.ProtectedMedia(SiteException.ProtectedMedia("player.example.com"), pageHost = "www.replay.example"),
            PreviewActions,
        )
    }
}

@Preview(device = Devices.TV_1080p)
@Composable
private fun SignInRejectedPreview() {
    OpenCtvTheme {
        PageQuestionPanel(
            PageQuestion.SignIn("nas.maison", realm = "", isForPage = true, isInClear = true, rejectedCount = 1, user = "admin"),
            PreviewActions,
        )
    }
}
