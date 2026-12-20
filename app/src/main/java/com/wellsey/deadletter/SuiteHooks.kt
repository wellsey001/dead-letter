package com.wellsey.deadletter

import android.content.Context
import android.content.Intent
import org.json.JSONObject

/** What this app adds to its link with Knock-Off. Suite.java checks who's asking. */
object SuiteHooks : SuiteBase() {
    /** The Gmail app password is locked with this phone's own key, so it travels separately. */
    override fun secrets(ctx: Context): JSONObject? {
        val v = Vault(ctx)
        val email = v.email ?: return null
        return JSONObject().put("email", email).put("password", v.password() ?: return null)
    }

    override fun restoreSecrets(ctx: Context, o: JSONObject) = Vault(ctx).save(o.getString("email"), o.getString("password"))
}
