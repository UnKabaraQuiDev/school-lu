// Set the theme before the first paint, even if storage is disabled.
(() => {
    const root = document.documentElement;
    let theme;
    try { theme = localStorage.getItem('theme'); } catch {}
    root.classList.toggle('dark', theme ? theme === 'dark' : matchMedia('(prefers-color-scheme: dark)').matches);

    const page = location.pathname.replace(/index\.html$/, '');
    function reportUrl(path, suffix = '') {
        const reference = path.replace(/^\/exam-db\/(?=.)/, '') + suffix;
        return '/report.html?' + new URLSearchParams({reference});
    }

    window.updateViewerReport = image => {
        const exercise = image.closest('.exercise');
        const link = document.getElementById('viewer-report');
        const path = exercise.dataset.examPath || page;
        link.href = reportUrl(path, exercise.dataset.exercise + '/' + image.dataset.document);
    };

    document.addEventListener('DOMContentLoaded', () => {
        const header = document.createElement('header');
        header.className = 'site-header';
        header.innerHTML = `
            <div class="site-bar">
                <a class="brand" href="/">
                    <img src="/imgs/logo.svg" width="28" height="28" alt="">
                    School.lu
                </a>
                <nav>
                    <a href="/exam-db/" data-i18n="nav.exams">Exams</a>
                    <a href="/exam-db/coverage/" data-i18n="coverage">Coverage</a>
                    <a href="/exam-db/calendar/" data-i18n="calendar">Calendar</a>
                    <a href="/learn/" data-i18n="learn.title">Practice</a>
                    <a href="/history.html" data-i18n="history.title">History</a>
                    <a class="report-link" target="_blank" rel="noopener" data-i18n="report.title">Report an issue</a>
                </nav>
                <div class="preferences">
                    <select aria-label="Language" data-i18n-aria-label="language">
                        <option value="en">English</option>
                        <option value="fr">Français</option>
                        <option value="de">Deutsch</option>
                    </select>
                    <button type="button" aria-label="Dark mode" data-i18n-aria-label="dark">
                        <span class="theme-icon moon" aria-hidden="true"></span>
                        <span class="theme-icon sun" aria-hidden="true"></span>
                    </button>
                </div>
            </div>`;
        const report = header.querySelector('.report-link');
        report.href = reportUrl(page);
        const viewer = document.getElementById('image-viewer');
        if (viewer) {
            const link = report.cloneNode(true);
            link.id = 'viewer-report';
            link.className = 'absolute top-4 left-4 z-30 rounded-lg bg-white/10 p-2 text-sm text-white hover:bg-white/20';
            viewer.append(link);
        }
        if (document.querySelector('.matrix')) {
            header.querySelectorAll('a').forEach(link => {
                link.target = '_blank';
                link.rel = 'noopener';
            });
        }
        const active = [...header.querySelectorAll('nav a')].find(link => link.pathname === page);
        if (active) active.setAttribute('aria-current', 'page');
        const toggle = header.querySelector('button');
        toggle.setAttribute('aria-pressed', root.classList.contains('dark'));
        toggle.onclick = () => {
            const dark = root.classList.toggle('dark');
            toggle.setAttribute('aria-pressed', dark);
            try { localStorage.setItem('theme', dark ? 'dark' : 'light'); } catch {}
        };
        header.querySelector('select').onchange = event => setLanguage(event.target.value);
        document.body.prepend(header);
    });
})();
