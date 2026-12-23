package com.mandrecode.tempo.backend.features.accounts.routes

internal fun escapeHtml(value: String): String =
    buildString(value.length) {
        for (ch in value) {
            when (ch) {
                '&' -> append("&amp;")
                '<' -> append("&lt;")
                '>' -> append("&gt;")
                '"' -> append("&quot;")
                '\'' -> append("&#39;")
                else -> append(ch)
            }
        }
    }

internal fun renderDeletionPageHtml(
    nonce: String,
    csrfToken: String,
    oidcNonceHash: String,
    googleWebClientId: String,
): String {
    val webSection =
        if (googleWebClientId.isNotEmpty()) {
            renderGoogleSignInSection(
                nonce = nonce,
                csrfToken = csrfToken,
                oidcNonceHash = oidcNonceHash,
                googleWebClientId = googleWebClientId,
            )
        } else {
            renderUnavailableSection()
        }

    return """
        <!doctype html>
        <html lang="en">
        <head>
          <meta charset="utf-8" />
          <meta name="viewport" content="width=device-width, initial-scale=1" />
          <title>Delete Tempo Cloud Account</title>
          ${pageStyles(nonce)}
        </head>
        <body>
          <h1>Delete your Tempo cloud account</h1>
          <p>Deleting your Tempo cloud account immediately removes your account record, registered devices, and linked sign-in identifiers from Tempo servers.</p>
          <div class="card">
            <h2>Delete inside the Tempo app</h2>
            <p>Open <strong>Tempo &rarr; Settings &rarr; Cloud Account</strong> to export your cloud data as JSON or delete your cloud account immediately.</p>
          </div>
          <div class="card">
            <h2>What happens when you delete your account</h2>
            <ul>
              <li>Local data stored on your devices remains untouched.</li>
              <li>Shared lists where you are the only member are permanently deleted from Tempo servers.</li>
              <li>Shared lists you own with other members stay active and ownership transfers to another member.</li>
              <li>Items you added to other people&#39;s shared lists remain without your account attached.</li>
            </ul>
            <p class="muted">Unlinked anonymous cloud accounts with no activity for 12 months are automatically purged.</p>
          </div>
          $webSection
        </body>
        </html>
        """.trimIndent()
}

internal fun renderResultPageHtml(
    nonce: String,
    heading: String,
    message: String,
): String =
    """
    <!doctype html>
    <html lang="en">
    <head>
      <meta charset="utf-8" />
      <meta name="viewport" content="width=device-width, initial-scale=1" />
      <title>${escapeHtml(heading)} - Tempo</title>
      ${pageStyles(nonce)}
    </head>
    <body>
      <h1>${escapeHtml(heading)}</h1>
      <p>${escapeHtml(message)}</p>
      <p><a href="$WEB_DELETE_PATH">Return to account deletion page</a></p>
    </body>
    </html>
    """.trimIndent()

private fun pageStyles(nonce: String): String =
    """
    <style nonce="${escapeHtml(nonce)}">
      body { font-family: system-ui, -apple-system, sans-serif; max-width: 640px; margin: 40px auto; padding: 0 20px; line-height: 1.5; color: #1b1b1f; background: #fff; }
      h1 { font-size: 1.6rem; margin-bottom: 0.75rem; }
      h2 { font-size: 1.15rem; margin-top: 1.5rem; }
      .card { border: 1px solid #d9d9e0; border-radius: 12px; padding: 16px 20px; margin: 16px 0; }
      .danger { background: #b3261e; color: #fff; border: 0; border-radius: 8px; padding: 10px 18px; font-size: 1rem; cursor: pointer; }
      .danger:disabled { opacity: 0.5; cursor: not-allowed; }
      .muted { color: #555760; font-size: 0.92rem; }
      a { color: #0b57d0; }
    </style>
    """.trimIndent()

private fun renderGoogleSignInSection(
    nonce: String,
    csrfToken: String,
    oidcNonceHash: String,
    googleWebClientId: String,
): String {
    val escapedNonce = escapeHtml(nonce)
    val escapedCsrf = escapeHtml(csrfToken)
    val escapedOidcNonceHash = escapeHtml(oidcNonceHash)
    val escapedClientId = escapeHtml(googleWebClientId)
    return """
        <div class="card">
          <h2>Delete a Google-linked cloud account from the web</h2>
          <p>Sign in with the Google account linked to Tempo to permanently delete your cloud account.</p>
          <div id="g_id_onload" data-client_id="$escapedClientId" data-nonce="$escapedOidcNonceHash" data-callback="handleGoogleCredential" data-auto_prompt="false"></div>
          <div class="g_id_signin" data-type="standard" data-size="large" data-theme="outline"></div>
          <form method="post" action="$WEB_DELETE_PATH">
            <input type="hidden" name="$WEB_DELETE_CSRF_FIELD" value="$escapedCsrf" />
            <input type="hidden" name="$WEB_DELETE_PROVIDER_FIELD" value="$WEB_DELETE_DEFAULT_PROVIDER" />
            <input type="hidden" id="idToken" name="$WEB_DELETE_ID_TOKEN_FIELD" value="" />
            <p id="verification-status" class="muted">Complete Google sign-in above to enable permanent deletion.</p>
            <button id="delete-btn" class="danger" type="submit" disabled>Delete linked cloud account</button>
          </form>
        </div>
        <script src="https://accounts.google.com/gsi/client" async defer nonce="$escapedNonce"></script>
        <script nonce="$escapedNonce">
          function handleGoogleCredential(response) {
            var tokenInput = document.getElementById("idToken");
            var button = document.getElementById("delete-btn");
            var status = document.getElementById("verification-status");
            if (response && response.credential) {
              tokenInput.value = response.credential;
              button.disabled = false;
              status.textContent = "Google identity verified. Submit the button below to permanently delete your cloud account.";
            }
          }
        </script>
        """.trimIndent()
}

private fun renderUnavailableSection(): String =
    """
    <div class="card">
      <h2>Web sign-in deletion unavailable</h2>
      <p class="muted">Browser-based Google sign-in is not configured on this server. You can delete your account directly in the Tempo app at any time. Unlinked anonymous accounts with no activity for 12 months are purged automatically.</p>
    </div>
    """.trimIndent()
