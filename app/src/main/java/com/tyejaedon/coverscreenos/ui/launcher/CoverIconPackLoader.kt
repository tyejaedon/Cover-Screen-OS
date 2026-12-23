package com.tyejaedon.coverscreenos.ui.launcher

import android.content.ComponentName
import android.content.Context
import android.graphics.drawable.Drawable
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.io.InputStream

/**
 * Clean-room ADW / Lawnicons `appfilter.xml` icon-pack loader with safe fallback.
 */
object CoverIconPackLoader {

    internal fun parseAppFilterXml(inputStream: InputStream): Map<String, String> {
        val mapping = HashMap<String, String>()
        val parser = XmlPullParserFactory.newInstance().newPullParser()
        parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
        parser.setInput(inputStream, "UTF-8")
        var eventType = parser.eventType
        while (eventType != XmlPullParser.END_DOCUMENT) {
            if (eventType == XmlPullParser.START_TAG && parser.name == "item") {
                val component = parser.getAttributeValue(null, "component")?.trim()
                val drawable = parser.getAttributeValue(null, "drawable")?.trim()
                if (!component.isNullOrEmpty() && !drawable.isNullOrEmpty()) {
                    mapping[component] = drawable
                }
            }
            eventType = parser.next()
        }
        return mapping
    }

    fun loadIconFromPack(
        context: Context,
        iconPackPackage: String,
        componentName: ComponentName,
    ): Drawable? {
        return runCatching {
            val packResources = context.packageManager.getResourcesForApplication(iconPackPackage)
            val appFilterResId = packResources.getIdentifier("appfilter", "xml", iconPackPackage)
            if (appFilterResId == 0) return null
            val componentKey = "ComponentInfo{${componentName.packageName}/${componentName.className}}"
            val parser = packResources.getXml(appFilterResId)
            var drawableName: String? = null
            var event = parser.eventType
            while (event != XmlPullParser.END_DOCUMENT) {
                if (event == XmlPullParser.START_TAG && parser.name == "item") {
                    if (parser.getAttributeValue(null, "component") == componentKey) {
                        drawableName = parser.getAttributeValue(null, "drawable")
                        break
                    }
                }
                event = parser.next()
            }
            parser.close()
            val cleanName = drawableName?.takeIf { it.isNotBlank() } ?: return null
            val drawableId = packResources.getIdentifier(cleanName, "drawable", iconPackPackage)
            if (drawableId != 0) packResources.getDrawable(drawableId, null) else null
        }.getOrNull()
    }
}
