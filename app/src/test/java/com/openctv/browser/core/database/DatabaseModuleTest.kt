package com.openctv.browser.core.database

import android.content.Context
import androidx.room.Room
import androidx.room.RoomDatabase
import com.google.common.truth.Truth.assertThat
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.slot
import io.mockk.unmockkStatic
import org.junit.After
import org.junit.Test
import org.koin.android.ext.koin.androidContext
import org.koin.dsl.koinApplication

/** Nom du fichier de la base ; ceux des préférences sont figés par `StoredPreferencesTest`. */
class DatabaseModuleTest {

    @After
    fun tearDown() = unmockkStatic(Room::class)

    @Test
    fun `Given favorites and history copied from an OpenCTV install When the app opens its database Then it reads the same file`() {
        // Given : les données sont copiées telles quelles d'un paquet à l'autre, sans code de migration.
        val fileName = slot<String>()
        val builder = mockk<RoomDatabase.Builder<OpenCtvDatabase>>()
        every { builder.addMigrations(*anyVararg()) } returns builder
        every { builder.build() } returns mockk()
        mockkStatic(Room::class)
        every { Room.databaseBuilder(any(), OpenCtvDatabase::class.java, capture(fileName)) } returns builder
        val context = mockk<Context>()
        every { context.applicationContext } returns context
        val app = koinApplication {
            androidContext(context)
            modules(databaseModule)
        }

        // When
        app.koin.get<OpenCtvDatabase>()

        // Then
        assertThat(fileName.captured).isEqualTo("openctv.db")
        app.close()
    }
}
