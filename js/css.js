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
                    <svg width="28" height="28" viewBox="0 0 28 28" fill="none" aria-hidden="true">
                        <rect width="28" height="28" rx="7" fill="#1d4ed8"/>
                        <path d="M5 7Q10 6 14 9Q18 6 23 7V20Q18 19 14 22Q10 19 5 20ZM14 9V22" stroke="white" stroke-width="1.6"/>
                    </svg>
                    School.lu
                </a>
                <nav>
                    <a href="/exam-db/" data-i18n="nav.exams">Exams</a>
                    <a href="/exam-db/coverage/" data-i18n="coverage">Coverage</a>
                    <a href="/exam-db/calendar/" data-i18n="calendar">Calendar</a>
                    <a href="/learn.html" data-i18n="learn.title">Practice</a>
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
                        <svg width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" aria-hidden="true">
                            <path class="moon" d="M21 13A9 9 0 1 1 11 3a8 8 0 0 0 10 10Z"/>
                            <path class="sun" d="M12 2V5M12 19V22M2 12H5M19 12H22M5 5L7 7M17 17L19 19M5 19L7 17M17 7L19 5M17 12a5 5 0 1 1-10 0a5 5 0 1 1 10 0"/>
                        </svg>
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
