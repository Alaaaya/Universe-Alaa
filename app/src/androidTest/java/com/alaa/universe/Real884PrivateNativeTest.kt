package com.alaa.universe

import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONObject
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Owner-authorized provider configuration is injected at runtime, never packaged or logged. */
@RunWith(AndroidJUnit4::class)
class Real884PrivateNativeTest {
    @Test fun privateProviderAutomaticallyFallsBack() {
        val ctx=InstrumentationRegistry.getInstrumentation().targetContext
        val config=File(ctx.filesDir,"native-private-provider.json")
        val repository=ProviderRepository(CredentialVault.named(ctx,"native-private-884-proof"))
        try {
            assertTrue("Private runtime configuration missing",config.isFile)
            val data=JSONObject(config.readText())
            val server=data.getString("server").trimEnd('/')
            val username=data.getString("username")
            val password=data.getString("password")
            val m3u=Uri.parse("$server/get.php").buildUpon().appendQueryParameter("username",username)
                .appendQueryParameter("password",password).appendQueryParameter("type","m3u_plus")
                .appendQueryParameter("output","ts").build().toString()
            val login=ProviderLogin("Private native provider proof","",m3uUrl=m3u,allowHttp=server.startsWith("http://"))
            val snapshot=repository.prepareConnect(login,loadAllCategories=false).invoke()
            val resolved=ProviderRepository(CredentialVault.named(ctx,"native-private-884-proof")).login()
            assertTrue("Automatic fallback must persist resolved Xtream mode",resolved!=null && resolved.m3uUrl.isBlank())
            assertTrue("Resolved provider credentials must match private input",resolved!!.server.trimEnd('/')==server && resolved.username==username && resolved.password==password)
            assertTrue("Authenticated provider must return categories",snapshot.categories.isNotEmpty())
            File(ctx.getExternalFilesDir(null),"real-provider-native-redacted.json").writeText(JSONObject()
                .put("nativeRepositoryAutomaticFallback",true).put("resolvedXtreamLoginPersisted",true)
                .put("credentialsMatchPrivateRuntimeInput",true).put("categoryCount",snapshot.categories.size)
                .put("firstCategoryEntries",snapshot.entries.size).put("fullCatalogueEnumerated",false).toString(2))
        } finally { config.delete();repository.clear() }
    }
}
