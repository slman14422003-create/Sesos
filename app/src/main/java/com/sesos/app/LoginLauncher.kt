package com.sesos.app

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.browser.customtabs.CustomTabsIntent

object LoginLauncher {
    fun open(ctx: Context, site: Site, url: String? = null) {
        if (url == null) {
            ctx.startActivity(
                Intent(ctx, LoginActivity::class.java).putExtra(LoginActivity.EX_SITE, site.id)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
            return
        }
        val target = Uri.parse(url ?: site.loginUrl)
        val tabs = CustomTabsIntent.Builder().setShowTitle(true).setUrlBarHidingEnabled(true).build()
        tabs.intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            tabs.launchUrl(ctx, target)
        } catch (_: ActivityNotFoundException) {
            // no browser that supports Custom Tabs: any browser that can open the link
            ctx.startActivity(Intent(Intent.ACTION_VIEW, target).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }
}
