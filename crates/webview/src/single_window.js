// Run by the renderer (`renderer.rs`) in every new script context of a WebView without
// multiple-window support (Android's default), before the page's own scripts. Blink there
// opens no new window: a request for one (window.open, a link or a form with a new target)
// navigates the top frame instead, keeping the request (a form's POST body, the referrer, the
// user gesture), and window.open returns that window. Chromium in the helper always supports
// multiple windows, so this retargets such requests to "_top" before Blink sees them. What it
// misses (detached links, modified clicks) still reaches the helper's OnBeforePopup, which
// loads the URL in the view.
(function () {
    'use strict';
    var open = window.open;
    var special = { _self: 1, _top: 1, _parent: 1, _unfencedtop: 1 };

    // Whether `name` is a frame's name in this page (a named target loads there).
    function named(name) {
        function find(w) {
            try {
                var c = w[name];
                if (c && c !== w && c.window === c) {
                    return true;
                }
            } catch (e) {
                // A cross-origin window without such a child.
            }
            var n = 0;
            try {
                n = w.length;
            } catch (e) {
                return false;
            }
            for (var i = 0; i < n; i++) {
                if (find(w[i])) {
                    return true;
                }
            }
            return false;
        }
        try {
            if (window.top.name === name) {
                return true;
            }
        } catch (e) {
            // A cross-origin top.
        }
        return find(window.top);
    }

    // Whether a target would open a new window; `blank` is what an empty one means.
    function opensWindow(target, blank) {
        if (target === undefined || target === null || target === '') {
            return blank;
        }
        target = String(target);
        var lower = target.toLowerCase();
        if (lower === '_blank') {
            return true;
        }
        return !special[lower] && !named(target);
    }

    function baseTarget(doc) {
        var base = doc.querySelector('base[target]');
        return base ? base.getAttribute('target') : '';
    }

    // Retargets `element` (a link, a form or a submit button) to the top frame until the
    // current task ends, if its target would open a window.
    function retarget(element, attribute, fallback) {
        var target = element.getAttribute(attribute);
        if (!opensWindow(target === null ? fallback : target, false)) {
            return;
        }
        element.setAttribute(attribute, '_top');
        setTimeout(function () {
            if (target === null) {
                element.removeAttribute(attribute);
            } else {
                element.setAttribute(attribute, target);
            }
        }, 0);
    }

    function retargetForm(form, submitter) {
        if (submitter && submitter.hasAttribute('formtarget')) {
            retarget(submitter, 'formtarget', null);
        } else {
            retarget(form, 'target', baseTarget(form.ownerDocument));
        }
    }

    window.open = {
        open: function (url, target, features) {
            if (!opensWindow(target, true)) {
                return open.apply(this, arguments);
            }
            var w = open.call(this, url === undefined ? '' : url, '_top');
            return /(^|[\s,])(noopener|noreferrer)([\s,=]|$)/i.test(String(features || ''))
                ? null : w;
        }
    }.open;

    addEventListener('click', function (e) {
        var path = e.composedPath ? e.composedPath() : [e.target];
        for (var i = 0; i < path.length; i++) {
            var el = path[i];
            if (el && el.localName && (el.localName === 'a' || el.localName === 'area')
                    && el.hasAttribute('href')) {
                retarget(el, 'target', baseTarget(el.ownerDocument));
                return;
            }
        }
    }, true);

    addEventListener('submit', function (e) {
        retargetForm(e.target, e.submitter);
    }, true);

    // form.submit() fires no submit event.
    var submit = HTMLFormElement.prototype.submit;
    HTMLFormElement.prototype.submit = {
        submit: function () {
            retargetForm(this, null);
            return submit.apply(this, arguments);
        }
    }.submit;
})();
