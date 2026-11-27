package com.example.bridge

import android.webkit.CookieManager

/**
 * Abstraction for safely clearing WebView session and persistent cookies on explicit logout.
 * Injecting this interface allows deterministic testing without relying on a live Chromium engine.
 */
interface WebSessionCleaner {
    /**
     * Asynchronously removes both session and persistent WebView cookies, flushes the deletion
     * to disk inside the completion callback, and then invokes [onComplete].
     */
    fun clearAllCookies(onComplete: () -> Unit = {})
}

class AndroidWebSessionCleaner : WebSessionCleaner {
    override fun clearAllCookies(onComplete: () -> Unit) {
        val started = runCatching {
            val cookieManager = CookieManager.getInstance()
            cookieManager.removeAllCookies {
                runCatching { cookieManager.flush() }
                onComplete()
            }
            true
        }.getOrDefault(false)

        if (!started) {
            onComplete()
        }
    }

    companion object {
        /**
         * Targeted trusted-origin WebStorage cleanup executed on explicit logout.
         *
         * Removes ONLY authentication tokens (`darayi-auth-token`) and account-scoped cached keys
         * (`darayi-acct-*`) from `localStorage` and `sessionStorage` so guest preferences, theme
         * settings, and unrelated offline app data are never deleted accidentally.
         */
        const val CLEAR_WEB_AUTH_STORAGE_JS: String = """
            (function() {
              try {
                window.__daraeiHadAuthToken = false;
                localStorage.removeItem('darayi-auth-token');
                sessionStorage.removeItem('darayi-auth-token');
                var removeAccountKeys = function(storage) {
                  var keys = [];
                  for (var i = 0; i < storage.length; i++) {
                    var k = storage.key(i);
                    if (k && k.indexOf('darayi-acct-') === 0) {
                      keys.push(k);
                    }
                  }
                  for (var j = 0; j < keys.length; j++) {
                    storage.removeItem(keys[j]);
                  }
                };
                removeAccountKeys(localStorage);
                removeAccountKeys(sessionStorage);
              } catch (e) {}
            })();
        """
    }
}
