package com.local.htmlreader.web

import com.local.htmlreader.data.ReaderThemeMode

object ReaderScripts {

    /**
     * 注入阅读器核心脚本：
     * 1. 监听滚动并节流回传滚动比例 (0.0 ~ 1.0)
     * 2. 拦截同页 #锚点点击（兼容中文/URL编码/name 属性）
     * 3. 扫描 h1-h4 生成原生目录大纲
     * 4. 仅在初始无锚点且用户未操作时恢复上次阅读进度
     */
    fun bootstrapScript(initialProgress: Float): String = """
        (function() {
            function findTargetElement(rawHash) {
                if (!rawHash) return null;
                var clean = rawHash.replace(/^#/, '');
                if (!clean) return null;
                var decoded = clean;
                try { decoded = decodeURIComponent(clean); } catch (e) {}
                return document.getElementById(decoded)
                    || document.getElementById(clean)
                    || document.querySelector('[name="' + decoded.replace(/"/g, '\\"') + '"]')
                    || document.querySelector('[name="' + clean.replace(/"/g, '\\"') + '"]');
            }

            if (!window.__readerBootstrapped) {
                window.__readerBootstrapped = true;
                window.__readerUserInteracted = false;

                var timer = null;
                function reportProgress() {
                    var maxScroll = Math.max(1, document.documentElement.scrollHeight - window.innerHeight);
                    var ratio = Math.min(1, Math.max(0, window.scrollY / maxScroll));
                    if (window.ReaderBridge && window.ReaderBridge.onProgress) {
                        window.ReaderBridge.onProgress(ratio);
                    }
                }
                window.addEventListener('scroll', function() {
                    if (timer) clearTimeout(timer);
                    timer = setTimeout(reportProgress, 280);
                }, { passive: true });

                // 兼容内置目录 <a href="#..."> 点击跳转
                document.addEventListener('click', function(e) {
                    var a = e.target && e.target.closest ? e.target.closest('a[href]') : null;
                    if (!a) return;
                    var href = a.getAttribute('href') || '';
                    if (href.charAt(0) === '#' && href.length > 1) {
                        var el = findTargetElement(href);
                        if (el) {
                            e.preventDefault();
                            window.__readerUserInteracted = true;
                            el.scrollIntoView({ behavior: 'smooth', block: 'start' });
                            setTimeout(reportProgress, 350);
                        }
                    }
                }, true);
            }

            var headings = document.querySelectorAll('h1, h2, h3, h4');
            var toc = [];
            headings.forEach(function(el, idx) {
                var text = (el.innerText || el.textContent || '').trim();
                if (!text) return;
                if (!el.id) el.id = 'reader-heading-' + idx;
                toc.push({
                    level: parseInt(el.tagName.substring(1), 10) || 2,
                    text: text.substring(0, 80),
                    elementId: el.id
                });
            });
            if (window.ReaderBridge && window.ReaderBridge.onTocExtracted) {
                window.ReaderBridge.onTocExtracted(JSON.stringify(toc));
            }

            var targetRatio = $initialProgress;
            if (targetRatio > 0.005 && !window.location.hash && !window.__readerUserInteracted) {
                function applyScroll() {
                    if (window.location.hash || window.__readerUserInteracted) return;
                    var maxScroll = Math.max(0, document.documentElement.scrollHeight - window.innerHeight);
                    if (maxScroll > 0) {
                        window.scrollTo(0, Math.round(maxScroll * targetRatio));
                    }
                }
                requestAnimationFrame(applyScroll);
                setTimeout(applyScroll, 220);
            }
        })();
    """.trimIndent()

    fun themeScript(mode: ReaderThemeMode): String {
        val css = when (mode) {
            ReaderThemeMode.ORIGINAL -> ""
            ReaderThemeMode.SEPIA -> """
                html, body {
                    background-color: #F6EFE2 !important;
                    color: #2E261E !important;
                }
                article, main, section, .content, .container, div {
                    background-color: transparent !important;
                    color: #2E261E !important;
                }
                a { color: #8A4B08 !important; }
                pre, code {
                    background-color: #EBE1CE !important;
                    color: #2B2118 !important;
                }
                table, th, td { border-color: #D2C3A8 !important; }
            """.trimIndent()
            ReaderThemeMode.DARK -> """
                html, body {
                    background-color: #121417 !important;
                    color: #DCE1E8 !important;
                }
                article, main, section, .content, .container {
                    background-color: #121417 !important;
                    color: #DCE1E8 !important;
                }
                a { color: #7AB7FF !important; }
                pre, code {
                    background-color: #1E2228 !important;
                    color: #E6EDF3 !important;
                }
                table, th, td { border-color: #2D333B !important; }
                img { opacity: 0.9; }
            """.trimIndent()
        }

        val escaped = css.replace("\\", "\\\\").replace("`", "\\`")
        return """
            (function() {
                var id = 'native-reader-theme-style';
                var el = document.getElementById(id);
                var css = `$escaped`;
                if (!css) {
                    if (el) el.remove();
                    return;
                }
                if (!el) {
                    el = document.createElement('style');
                    el.id = id;
                    (document.head || document.documentElement).appendChild(el);
                }
                el.textContent = css;
            })();
        """.trimIndent()
    }

    fun scrollToElementScript(elementId: String): String {
        val safeId = elementId.replace("\\", "\\\\").replace("'", "\\'")
        return """
            (function() {
                var raw = '$safeId'.replace(/^#/, '');
                var decoded = raw;
                try { decoded = decodeURIComponent(raw); } catch (e) {}
                var el = document.getElementById(decoded)
                    || document.getElementById(raw)
                    || document.querySelector('[name="' + decoded.replace(/"/g, '\\"') + '"]')
                    || document.querySelector('[name="' + raw.replace(/"/g, '\\"') + '"]');
                if (el) {
                    window.__readerUserInteracted = true;
                    el.scrollIntoView({ behavior: 'smooth', block: 'start' });
                }
            })();
        """.trimIndent()
    }
}
