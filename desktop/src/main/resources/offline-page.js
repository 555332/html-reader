// JavaFX WebKit on Windows can paint half of a surrogate pair as a missing
// character. Keep the author's text for copying, searching and script reads.
(() => {
    if (!document.body) return;

    // JavaFX WebKit rasterizes a rounded overflow clip over the entire box.
    // On book-length pages the resulting mask can be hundreds of screens tall.
    // Keep overflow, layout and the corners of normal cards intact.
    function avoidHugeClipMasks() {
        const marker = 'data-jy-flat-clip';
        const style = document.createElement('style');
        style.textContent = '[' + marker + '] { border-radius: 0 !important; }';
        document.head.appendChild(style);
        let flattened = new Set();
        function updateClips() {
            const needed = new Set();
            const pending = [document.body];
            while (pending.length) {
                const box = pending.pop();
                if (box.offsetHeight >= 8192) {
                    const css = getComputedStyle(box);
                    if ((css.overflowX !== 'visible' || css.overflowY !== 'visible') &&
                        (flattened.has(box) || [css.borderTopLeftRadius, css.borderTopRightRadius,
                            css.borderBottomLeftRadius, css.borderBottomRightRadius].some(r => parseFloat(r) > 0))) {
                        needed.add(box);
                    }
                } else if (box !== document.body) continue;
                for (const child of box.children) {
                    if (child instanceof HTMLElement) pending.push(child);
                }
            }
            // Batch writes after layout reads. Restore the corners when the
            // document switches from a long chapter to a single quiz card.
            for (const box of flattened) if (!needed.has(box)) box.removeAttribute(marker);
            for (const box of needed) if (!flattened.has(box)) box.setAttribute(marker, '');
            flattened = needed;
        }
        updateClips();
        if (typeof ResizeObserver === 'function') new ResizeObserver(updateClips).observe(document.body);
    }
    if (document.head) avoidHugeClipMasks();
    if (document.querySelector('select.filter-sel') && document.getElementById('blindQuizBtn')) {
        const style = document.createElement('style');
        style.textContent = `
            select.filter-sel:not([multiple]) {
                -webkit-appearance:none; appearance:none;
                box-sizing:border-box; padding-right:26px;
                background-image:linear-gradient(45deg,transparent 50%,currentColor 50%),
                                 linear-gradient(135deg,currentColor 50%,transparent 50%);
                background-position:calc(100% - 13px) 52%,calc(100% - 9px) 52%;
                background-size:4px 4px; background-repeat:no-repeat;
            }
            .filter-sel, .btn, .dash-export-btn { line-height:1.4; }
            .topbar button, .seg-group button, .blind-banner button { -webkit-appearance:none; }
        `;
        document.head.appendChild(style);
    }

    // Local vectors avoid a remote emoji service, font downloads and native bridges.
    const icons = {
        '📘': '<rect x="4" y="2" width="16" height="20" rx="2" fill="#1972bf"/><path fill="#45bce8" d="M7 2h13v16H7z"/><path fill="#e4eff7" d="M6 19h13v2H6z"/>',
        '📝': '<path fill="#e1e9f3" stroke="#9bafc5" d="M3 2h14v20H3z"/><path stroke="#6b87ab" d="M6 6h8M6 10h8M6 14h4"/><path fill="#edb030" d="M9 17L19 7l3 3-10 10-4 1z"/><path fill="#e36369" d="M19 7l2-2 3 3-2 2z"/>',
        '🎯': '<circle cx="10.5" cy="13.5" r="10" fill="#ef415a"/><circle cx="10.5" cy="13.5" r="7" fill="#fff"/><circle cx="10.5" cy="13.5" r="4.5" fill="#ef415a"/><circle cx="10.5" cy="13.5" r="2" fill="#fff"/><path stroke="#31528d" stroke-width="2" d="M10 14L21 3"/><path fill="#49add9" d="M16 4l5-4v4h3l-4 4h-4z"/>',
        '📜': '<path fill="#d48c4e" d="M2 3h18v18H5V8H2z"/><path fill="#ffdfa5" d="M4 2h15q3 0 3 4v12h-4v3H6V5Q6 2 4 2"/><path stroke="#bc8041" d="M9 7h10M9 10h9M9 13h7"/><path fill="#e7ac68" d="M3 17h15q0 4 3 4H7q-4 0-4-4"/>',
        '🌙': '<path fill="#f6bd35" d="M18 1A10 10 0 0 1 2 16A11 11 0 1 0 18 1"/>',
        '💾': '<path fill="#48505d" d="M2 2h17l3 3v17H2z"/><path fill="#c8d2de" d="M7 2h11v8H7zM5 13h14v9H5z"/><path fill="#374153" d="M13 3h3v5h-3z"/><path stroke="#8597ab" d="M7 16h10M7 19h10"/>',
        '📌': '<g transform="rotate(38 12 12)"><path fill="#64748b" d="M11 13h2l-1 11z"/><path fill="#e94357" d="M6 2h12v3h-2v6l4 4H4l4-4V5H6z"/></g>',
        '📍': '<path stroke="#596373" stroke-width="1.8" d="M12 10v13"/><circle cx="12" cy="7" r="6" fill="#ea4054"/><circle cx="10" cy="5" r="2" fill="#ffadb1"/>',
        '🔗': '<g fill="none" stroke="#7593b4" stroke-width="2.7" stroke-linecap="round"><path d="M10 7l3-3a5 5 0 0 1 7 7l-3 3M14 17l-3 3a5 5 0 0 1-7-7l3-3M8 16l8-8"/></g>',
        '🃏': '<rect x="4" y="1" width="16" height="22" rx="2" fill="#f5f1e8" stroke="#8994ac"/><path fill="#9e65be" d="M6 7l4 2 2-5 2 5 4-2-2 6H8z"/><circle fill="#eb5865" cx="12" cy="14" r="2"/><path stroke="#54648f" fill="none" d="M8 16q4 6 8 0"/>',
        '🔀': '<rect x="1" y="1" width="22" height="22" rx="5" fill="#439be2"/><path stroke="#fff" stroke-width="2" fill="none" d="M4 7h3q2 0 5 5t5 5h2M4 17h3q2 0 5-5t5-5h2"/><path fill="#fff" d="M16 4l5 3-5 3zm0 10 5 3-5 3z"/>',
        '👁': '<path fill="#fff" stroke="#79543e" stroke-width="2" d="M1 12Q12-3 23 12Q12 26 1 12Z"/><circle cx="12" cy="12" r="6" fill="#95663d"/><circle cx="12" cy="12" r="3.7" fill="#27252a"/><circle cx="10" cy="10" r="1.5" fill="white"/>',
        '🧪': '<g transform="rotate(35 12 12)"><path fill="#d6f3fb" stroke="#59acc7" stroke-width="1.5" d="M8 2h8v16a4 4 0 1 1-8 0zM6 2h12"/><path fill="#36bb91" d="M9 11h6v7a3 3 0 1 1-6 0z"/></g>',
        '📋': '<rect x="4" y="3" width="16" height="20" rx="2" fill="#bb8652"/><path fill="#fff" d="M6 5h12v16H6z"/><path stroke="#8695a5" d="M8 10h8M8 14h8M8 18h6"/><rect x="8" y="1" width="8" height="5" rx="2" fill="#8293a4"/>',
        '🔍': '<path stroke="#5c6776" stroke-width="4" stroke-linecap="round" d="M15 15l6 6"/><circle cx="10" cy="10" r="7.5" fill="#caf0ff" stroke="#7d95aa" stroke-width="2.5"/>',
        '🗂': '<path fill="#bd8538" d="M2 4h8l2 3h10v14H2z"/><path fill="#eee" d="M4 6h14v13H4z"/><path fill="#ebbb65" d="M1 10h22l-2 11H3z"/>',
        '📎': '<path fill="none" stroke="#8093a7" stroke-width="2.2" stroke-linecap="round" d="M20 10L10 20A5 5 0 0 1 3 13l10-10a4 4 0 0 1 6 6L9 19a2 2 0 0 1-3-3l9-9"/>',
        '🎉': '<path fill="#f6b844" d="M2 22 7 6l11 11z"/><path stroke="#db475f" stroke-width="2.5" d="M5 12l7 7M4 16l3 4"/><path stroke="#4b94cf" stroke-width="2" fill="none" d="M11 7q4-2 1-6m5 10q4-4 6-1"/><circle cx="19" cy="4" r="2" fill="#da4863"/>',
        '🙈': '<circle cx="12" cy="12" r="10" fill="#925e3b"/><ellipse cx="12" cy="15" rx="6" ry="7" fill="#f3bf8d"/><ellipse cx="12" cy="17" rx="2" ry="1.7" fill="#613925"/><path stroke="#cc925e" stroke-linecap="round" stroke-width="6" d="M4 18l4-9m12 9-4-9"/>'
    };
    const pattern = new RegExp('[' + Object.keys(icons).join('') + ']\uFE0F?', 'gu');
    const excluded = 'script,style,noscript,textarea,select,option,code,pre,svg,math,[contenteditable],[data-jy-icon]';
    function decorate(node) {
        const text = node.data;
        if (!/[\ud800-\udbff]/.test(text) || !node.parentElement || node.parentElement.closest(excluded)) return;
        let match, from = 0;
        const parts = document.createDocumentFragment();
        pattern.lastIndex = 0;
        while ((match = pattern.exec(text))) {
            const glyph = match[0];
            const end = pattern.lastIndex;
            // Preserve joined emoji sequences and skin-tone modifiers.
            if (text[match.index - 1] === '\u200d' || text[end] === '\u200d' ||
                (text.codePointAt(end) >= 0x1f3fb && text.codePointAt(end) <= 0x1f3ff)) continue;
            if (match.index > from) parts.appendChild(document.createTextNode(text.slice(from, match.index)));
            const icon = document.createElement('span');
            icon.setAttribute('data-jy-icon', '');
            icon.style.cssText = 'display:inline-block;position:relative;width:1.06em;height:1.06em;vertical-align:-.15em;flex:none;pointer-events:none;line-height:1';
            icon.setAttribute('role', 'img');
            icon.setAttribute('aria-label', glyph);
            icon.innerHTML = '<svg xmlns="http://www.w3.org/2000/svg" aria-hidden="true" viewBox="0 0 24 24" style="position:absolute;left:0;top:0;width:100%;height:100%">' +
                icons[glyph.slice(0,2)] + '</svg>';
            const label = document.createElement('span');
            label.style.cssText = 'display:none!important';
            label.textContent = glyph;
            icon.appendChild(label);
            parts.appendChild(icon);
            from = end;
        }
        if (!from) return;
        if (from < text.length) parts.appendChild(document.createTextNode(text.slice(from)));
        node.parentNode.replaceChild(parts, node);
    }
    function update(root) {
        if (!root.isConnected) return;
        if (root.nodeType === 3) return decorate(root);
        if (root.nodeType !== 1 || root.closest(excluded)) return;
        const walker = document.createTreeWalker(root, NodeFilter.SHOW_TEXT);
        const pending = [];
        while (walker.nextNode()) {
            if (/[\ud800-\udbff]/.test(walker.currentNode.data)) pending.push(walker.currentNode);
        }
        pending.forEach(decorate);
    }
    update(document.body);
    // Quiz buttons and status labels are frequently replaced via textContent.
    new MutationObserver(records => {
        for (const record of records) {
            if (record.type === 'characterData') decorate(record.target);
            else record.addedNodes.forEach(update);
        }
    }).observe(document.body, { childList:true, characterData:true, subtree:true });
})()
