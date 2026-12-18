package com.carlink.app

import android.app.Application
import android.content.Context
import com.andrerinas.openheadunit.HostIntegration
import com.andrerinas.openheadunit.utils.Settings
import com.carlink.app.update.ReleaseRepo
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28, 35], application = Application::class)
class AndroidAutoMediaSettingsTest {
    @After fun resetEngineDefault() {
        HostIntegration.syncMediaSessionWithAaMetadataByDefault = false
    }

    @Config(sdk = [35], application = CarLinkApplication::class)
    @Test fun onlyShiroMirrorsPhoneMetadataByDefault() {
        val app = RuntimeEnvironment.getApplication()
        val prefs = app.getSharedPreferences(Settings.PREFS_NAME, Context.MODE_PRIVATE)
        assertFalse(prefs.contains(Settings.KEY_SYNC_MEDIA_SESSION_AA_METADATA))
        assertEquals(ReleaseRepo.current == ReleaseRepo.SHIRO, Settings(app).syncMediaSessionWithAaMetadata)
    }

    @Test fun enablingTheHostDefaultAlsoWorksForAnExistingInstall() {
        HostIntegration.syncMediaSessionWithAaMetadataByDefault = false
        val settings = Settings(RuntimeEnvironment.getApplication())
        assertFalse(settings.syncMediaSessionWithAaMetadata)
        HostIntegration.syncMediaSessionWithAaMetadataByDefault = true
        assertTrue(settings.syncMediaSessionWithAaMetadata)
    }

    @Test fun savedChoiceOverridesTheHostDefault() {
        val app = RuntimeEnvironment.getApplication()
        Settings(app).syncMediaSessionWithAaMetadata = false
        HostIntegration.syncMediaSessionWithAaMetadataByDefault = true
        assertFalse(Settings(app).syncMediaSessionWithAaMetadata)
        Settings(app).syncMediaSessionWithAaMetadata = true
        HostIntegration.syncMediaSessionWithAaMetadataByDefault = false
        assertTrue(Settings(app).syncMediaSessionWithAaMetadata)
    }
}
