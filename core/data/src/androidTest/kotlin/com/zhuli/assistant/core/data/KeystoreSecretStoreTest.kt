package com.zhuli.assistant.core.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import com.zhuli.assistant.core.data.keystore.KeystoreCipher
import com.zhuli.assistant.core.data.keystore.KeystoreSecretStore
import com.zhuli.assistant.core.model.secret.SecretStoreError
import com.zhuli.assistant.core.model.secret.SecretStoreOutcome
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class KeystoreSecretStoreTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val prefsName = "zhuli_secrets_test"
    private val keyAlias = "zhuli.test.secretstore.v1"
    private lateinit var store: KeystoreSecretStore

    @Before
    fun setUp() {
        context.getSharedPreferences(prefsName, Context.MODE_PRIVATE).edit().clear().commit()
        store = KeystoreSecretStore(context, prefsName, KeystoreCipher(keyAlias))
    }

    @After
    fun tearDown() {
        context.getSharedPreferences(prefsName, Context.MODE_PRIVATE).edit().clear().commit()
    }

    @Test
    fun putGetDeleteRoundTripAndNeverStoresPlaintext() {
        val alias = "test.api_key"
        val secret = "sk-" + "T".repeat(32)

        assertThat(store.put(alias, secret)).isEqualTo(SecretStoreOutcome.Ok(Unit))
        assertThat(store.get(alias)).isEqualTo(SecretStoreOutcome.Ok(secret))

        val prefs = context.getSharedPreferences(prefsName, Context.MODE_PRIVATE)
        assertThat(prefs.all.keys).containsExactly("v1.$alias")
        assertThat(prefs.all.values.joinToString("|")).doesNotContain(secret)
        assertThat(prefs.all.values.joinToString("|")).startsWith("v1:")

        // New instance simulates a later process: it must decrypt from the same Keystore entry.
        val restarted = KeystoreSecretStore(context, prefsName, KeystoreCipher(keyAlias))
        assertThat(restarted.get(alias)).isEqualTo(SecretStoreOutcome.Ok(secret))

        assertThat(restarted.delete(alias)).isEqualTo(SecretStoreOutcome.Ok(Unit))
        assertThat(restarted.get(alias)).isEqualTo(SecretStoreOutcome.Ok(null))
        assertThat(prefs.all).isEmpty()
    }

    @Test
    fun rejectsInvalidAliasAndEmptyValue() {
        assertThat(store.put("Not Valid!", "value")).isEqualTo(
            SecretStoreOutcome.Failed(SecretStoreError.INVALID_ALIAS),
        )
        assertThat(store.put("test.empty", "")).isEqualTo(
            SecretStoreOutcome.Failed(SecretStoreError.INVALID_VALUE),
        )
        assertThat(store.get("test.empty")).isEqualTo(SecretStoreOutcome.Ok(null))
    }

    @Test
    fun tamperedCiphertextFailsClosedInsteadOfReturningGarbage() {
        val alias = "test.tampered"
        assertThat(store.put(alias, "original-secret-value")).isEqualTo(SecretStoreOutcome.Ok(Unit))
        context.getSharedPreferences(prefsName, Context.MODE_PRIVATE)
            .edit()
            .putString("v1.$alias", "v1:AAAAAAAAAAAAAAAA:BBBBBBBBBBBBBBBBBBBBBB")
            .commit()

        assertThat(store.get(alias)).isEqualTo(
            SecretStoreOutcome.Failed(SecretStoreError.CIPHERTEXT_CORRUPTED),
        )
    }
}
