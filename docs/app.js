(function () {
    'use strict';

    var root = document.documentElement;
    root.classList.add('js');

    var toggle = document.getElementById('theme-toggle');
    var media = window.matchMedia('(prefers-color-scheme: dark)');

    function effectiveTheme() {
        return root.dataset.theme || (media.matches ? 'dark' : 'light');
    }

    function syncToggleLabel() {
        if (!toggle) return;
        toggle.setAttribute(
            'aria-label',
            effectiveTheme() === 'dark' ? '切换到浅色主题' : '切换到深色主题'
        );
    }

    if (toggle) {
        toggle.addEventListener('click', function () {
            var next = effectiveTheme() === 'dark' ? 'light' : 'dark';
            root.dataset.theme = next;
            try {
                localStorage.setItem('dd-theme', next);
            } catch (_) {}
            syncToggleLabel();
        });
    }
    if (media.addEventListener) {
        media.addEventListener('change', syncToggleLabel);
    }
    syncToggleLabel();

    var toastEl = document.getElementById('toast');
    var toastTimer;

    function toast(message) {
        if (!toastEl) return;
        toastEl.textContent = message;
        toastEl.classList.add('show');
        window.clearTimeout(toastTimer);
        toastTimer = window.setTimeout(function () {
            toastEl.classList.remove('show');
        }, 1800);
    }

    document.querySelectorAll('[data-copy]').forEach(function (button) {
        button.addEventListener('click', function () {
            var text = button.getAttribute('data-copy') || '';
            function fallbackCopy() {
                var area = document.createElement('textarea');
                area.value = text;
                area.setAttribute('readonly', '');
                area.style.position = 'fixed';
                area.style.top = '-9999px';
                document.body.appendChild(area);
                area.select();
                var ok = false;
                try {
                    ok = document.execCommand('copy');
                } catch (_) {}
                document.body.removeChild(area);
                toast(ok ? '已复制 SHA-256' : '复制失败，请手动复制');
            }

            if (navigator.clipboard && window.isSecureContext) {
                navigator.clipboard.writeText(text).then(
                    function () {
                        toast('已复制 SHA-256');
                    },
                    fallbackCopy
                );
            } else {
                fallbackCopy();
            }
        });
    });

    var reveals = document.querySelectorAll('.reveal');
    if (!('IntersectionObserver' in window) ||
        mediaPrefersReducedMotion()) {
        reveals.forEach(function (el) {
            el.classList.add('in');
        });
        return;
    }

    var observer = new IntersectionObserver(function (entries, io) {
        entries.forEach(function (entry) {
            if (entry.isIntersecting) {
                entry.target.classList.add('in');
                io.unobserve(entry.target);
            }
        });
    }, {
        threshold: 0.12,
        rootMargin: '0px 0px -36px 0px'
    });

    reveals.forEach(function (el) {
        observer.observe(el);
    });

    function mediaPrefersReducedMotion() {
        return window.matchMedia('(prefers-reduced-motion: reduce)').matches;
    }
})();
