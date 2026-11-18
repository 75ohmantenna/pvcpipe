package org.schabi.newpipe.local.subscription

import android.app.Application
import android.content.ContentResolver
import android.content.ContextWrapper
import android.content.Intent
import android.net.Uri
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowToast
import org.schabi.newpipe.R

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class SubscriptionDocumentGrantTest {
    private val context = RuntimeEnvironment.getApplication()
    private val document = Uri.parse("content://test.documents/document/subscriptions.json")

    @Test
    fun importRejectsAWriteOnlyGrant() {
        assertFalse(
            persistSubscriptionGrant(
                context,
                document,
                Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
                Intent.FLAG_GRANT_READ_URI_PERMISSION
            )
        )
        assertEquals(context.getString(R.string.subscription_document_reselect), ShadowToast.getTextOfLatestToast())
    }

    @Test
    fun exportRejectsAReadOnlyGrant() {
        assertFalse(
            persistSubscriptionGrant(
                context,
                document,
                Intent.FLAG_GRANT_READ_URI_PERMISSION,
                Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            )
        )
        assertEquals(context.getString(R.string.subscription_document_reselect), ShadowToast.getTextOfLatestToast())
    }

    @Test
    fun deniedPersistablePermissionDoesNotAcceptATransientGrant() {
        val deniedContext = object : ContextWrapper(context) {
            override fun getContentResolver(): ContentResolver = throw SecurityException("Document grant revoked")
        }

        assertFalse(
            persistSubscriptionGrant(
                deniedContext,
                document,
                Intent.FLAG_GRANT_READ_URI_PERMISSION,
                Intent.FLAG_GRANT_READ_URI_PERMISSION
            )
        )
        assertEquals(context.getString(R.string.subscription_document_reselect), ShadowToast.getTextOfLatestToast())
    }

    @Test
    fun restoredConfirmationWithNoPickerFlagsUsesTheExistingReadGrant() {
        context.contentResolver.takePersistableUriPermission(document, Intent.FLAG_GRANT_READ_URI_PERMISSION)

        assertTrue(persistSubscriptionGrant(context, document, null, Intent.FLAG_GRANT_READ_URI_PERMISSION))
        val permission = context.contentResolver.persistedUriPermissions.single()
        assertEquals(document, permission.uri)
        assertTrue(permission.isReadPermission)
        assertFalse(permission.isWritePermission)
    }

    @Test
    fun restoredConfirmationWithNoPickerFlagsAsksAndroidToPersistTheOutstandingReadGrant() {
        assertTrue(persistSubscriptionGrant(context, document, null, Intent.FLAG_GRANT_READ_URI_PERMISSION))
        assertTrue(context.contentResolver.persistedUriPermissions.single().isReadPermission)
    }

    @Test
    fun exportPersistsOnlyTheRequiredWriteAccess() {
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        assertTrue(persistSubscriptionGrant(context, document, flags, Intent.FLAG_GRANT_WRITE_URI_PERMISSION))
        val permission = context.contentResolver.persistedUriPermissions.single()
        assertEquals(document, permission.uri)
        assertTrue(permission.isWritePermission)
        assertFalse(permission.isReadPermission)
    }
}
