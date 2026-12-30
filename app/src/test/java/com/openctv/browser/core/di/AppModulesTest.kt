package com.openctv.browser.core.di

import android.content.Context
import com.google.common.truth.Truth.assertThat
import com.openctv.browser.MainActivity
import com.openctv.browser.core.common.DispatcherProvider
import com.openctv.browser.core.common.TestDispatcherProvider
import com.openctv.browser.core.database.OpenCtvDatabase
import com.openctv.browser.features.settings.domain.ClearBrowsingData
import io.mockk.every
import io.mockk.mockk
import kotlin.reflect.KClass
import kotlinx.coroutines.test.StandardTestDispatcher
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.koin.android.ext.koin.androidContext
import org.koin.dsl.koinApplication
import org.koin.dsl.module

/**
 * Le vrai graphe Koin de l'app, sur un `Context` et une base factices : `by inject()` ne résout qu'au premier usage, une liaison
 * manquante ne se verrait sinon qu'à l'ouverture de l'écran concerné, sur la TV.
 */
class AppModulesTest {
    @get:Rule
    val filesDir = TemporaryFolder()

    /** Seul objet que l'activité construit elle-même (`by lazy`) : il n'a pas de liaison. */
    private val builtByTheActivity = setOf(ClearBrowsingData::class)

    private val app by lazy {
        val context = mockk<Context>()
        every { context.applicationContext } returns context
        every { context.filesDir } returns filesDir.root
        koinApplication {
            androidContext(context)
            modules(appModules)
            modules(
                module {
                    // Jamais avancé : les contrats sont construits, aucune lecture de fichier ne démarre.
                    single<DispatcherProvider> { TestDispatcherProvider(StandardTestDispatcher()) }
                    single<OpenCtvDatabase> { mockk(relaxed = true) }
                },
            )
        }
    }

    @After
    fun tearDown() = app.close()

    /** Types des propriétés `by inject()` de l'activité, lus sur la classe : une dépendance ajoutée est vérifiée d'office. */
    private fun injectedTypes(): List<KClass<*>> {
        val activity = MainActivity::class.java
        return activity.declaredFields
            .filter { it.name.endsWith(DelegateSuffix) }
            .map { it.name.removeSuffix(DelegateSuffix).replaceFirstChar(Char::uppercase) }
            .map { property -> activity.getDeclaredMethod("get$property").returnType.kotlin }
            .filterNot { it in builtByTheActivity }
    }

    @Test
    fun `Given the app modules When any screen asks for its dependencies Then every one of them is bound`() {
        val types = injectedTypes()

        val resolved = types.map { type -> app.koin.get<Any>(type) }

        assertThat(types).isNotEmpty()
        types.zip(resolved).forEach { (type, instance) -> assertThat(instance).isInstanceOf(type.java) }
    }

    private companion object {
        const val DelegateSuffix = "\$delegate"
    }
}
