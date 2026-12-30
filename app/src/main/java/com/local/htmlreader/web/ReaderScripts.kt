package com.local.htmlreader.web

import com.local.htmlreader.data.ReaderThemeMode
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

object ReaderScripts {
    // Returning a value through evaluateJavascript keeps arbitrary pages off the native bridge.
    const val outline = """
        (() => {
            const result = [];
            const nodes = document.querySelectorAll('h1,h2,h3,h4,h5,h6');
            for (let i = 0; i < nodes.length && result.length < 1500; i++) {
                const el = nodes[i], text = el.textContent.trim().slice(0, 100);
                if (!text) continue;
                result.push({ level: Number(el.tagName[1]), text, elementId: String(i) });
            }
            return result;
        })()
    """

    fun heading(index: Int) = """
        (() => {
            const el = document.querySelectorAll('h1,h2,h3,h4,h5,h6')[$index];
            if (el) el.scrollIntoView({behavior:'smooth'});
        })()
    """

    fun anchor(fragment: String) = """
        (() => {
            const id = ${Json.encodeToString(fragment)};
            const el = document.getElementById(id) || document.getElementsByName(id)[0];
            if (el) el.scrollIntoView({behavior:'smooth'});
            else if (!id || id.toLowerCase() === 'top') window.scrollTo(0,0);
        })()
    """

    fun theme(mode: ReaderThemeMode): String {
        val palette = when (mode) {
            ReaderThemeMode.ORIGINAL -> ""
            ReaderThemeMode.SEPIA -> "--paper:#f6efe2;--ink:#382f23;--link:#884709;--code:#ebe1ce"
            ReaderThemeMode.DARK -> "--paper:#131b18;--ink:#dee7df;--link:#9ad6bf;--code:#23322b"
        }
        val css = if (palette.isEmpty()) "" else """
            :root{$palette}
            html,body{background:var(--paper)!important;color:var(--ink)!important}
            article,main,section,div,p,span,blockquote,h1,h2,h3,h4,h5,h6,li,td,th{
                background-color:transparent!important;color:inherit!important}
            a{color:var(--link)!important}
            pre,code{background:var(--code)!important;color:var(--ink)!important}
        """
        return """
            (() => {
                const id = 'native-reader-theme-style', css = ${Json.encodeToString(css)};
                let style = document.getElementById(id);
                if (!css) { if (style) style.remove(); return; }
                if (!style) {
                    style = document.createElement('style');
                    style.id = id;
                    (document.head || document.documentElement).appendChild(style);
                }
                style.textContent = css;
            })()
        """
    }
}
