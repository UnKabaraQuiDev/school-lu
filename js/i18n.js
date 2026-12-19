const supportedLanguages = ['en', 'fr', 'de'];
let currentLanguage = 'en';
let messages = {};
let languageRequest = 0;

function translate(key, fallback = key) {
    return messages[key] || fallback;
}

function setLabel(element, key, fallback) {
    element.dataset.i18n = key;
    element.textContent = translate(key, fallback);
}

function reloadLanguage(root = document) {
    for (const element of root.querySelectorAll('[data-i18n]')) {
        const value = messages[element.dataset.i18n];
        if (value) element.textContent = value + (element.dataset.suffix || '');
    }
    for (const attr of ['aria-label', 'placeholder']) {
        const tag = 'data-i18n-' + attr;
        for (const element of root.querySelectorAll('[' + tag + ']')) {
            const value = messages[element.getAttribute(tag)];
            if (value) element.setAttribute(attr, value);
        }
    }
    for (const element of root.querySelectorAll('template')) reloadLanguage(element.content);
    for (const element of root.querySelectorAll('[data-timestamp]')) {
        element.textContent = new Date(Number(element.dataset.timestamp)).toLocaleString(currentLanguage);
    }
    for (const image of root.querySelectorAll('img[data-document]')) {
        const label = translate(image.dataset.document, image.dataset.document);
        image.alt = [translate('exercises.exercise', 'Exercise'), image.dataset.number, label].filter(Boolean).join(' ');
    }
    const names = new Intl.DisplayNames(currentLanguage, {type: 'language'});
    const codes = {English:'en', French:'fr', German:'de', Spanish:'es', Italian:'it',
        Chinese:'zh', Greek:'el', Latin:'la', Luxembourgish:'lb', Portuguese:'pt'};
    for (const flag of root.querySelectorAll('span[role="img"][title]')) {
        const code = flag.dataset.lang || codes[flag.title];
        if (!code) continue;
        flag.dataset.lang = code;
        flag.title = names.of(code);
        flag.setAttribute('aria-label', flag.title);
    }
    const month = new Intl.DateTimeFormat(currentLanguage, {month:'long', year:'numeric'});
    const weekday = new Intl.DateTimeFormat(currentLanguage, {weekday:'long'});
    for (const heading of root.querySelectorAll('.calendar h2[id^="month-"]')) {
        const [, year, number] = heading.id.split('-');
        heading.textContent = month.format(new Date(year, number - 1, 1));
    }
    root.querySelectorAll('.month thead th').forEach((cell, index) => {
        cell.textContent = weekday.format(new Date(2024, 0, index % 7 + 1)); // Jan 1 was Monday.
    });
}

async function setLanguage(language) {
    if (!supportedLanguages.includes(language)) language = 'en';
    const request = ++languageRequest;
    const paths = ['/i18n/'];
    if (location.pathname.startsWith('/exam-db/')) paths.push('/exam-db/i18n/');
    const selector = document.querySelector('.preferences select');
    try {
        const dictionaries = await Promise.all(paths.map(async path => {
            const response = await fetch(path + language + '.json');
            if (!response.ok) throw new Error(response.statusText);
            return response.json();
        }));
        if (request !== languageRequest) return;
        messages = Object.assign({}, ...dictionaries);
        currentLanguage = language;
        document.documentElement.lang = language;
        reloadLanguage();
        try { localStorage.setItem('language', language); } catch {}
    } catch (error) {
        console.error('Unable to load translations', error);
    }
    if (request === languageRequest && selector) selector.value = currentLanguage;
}

document.addEventListener('DOMContentLoaded', () => {
    let language = navigator.language.split('-')[0];
    try { language = localStorage.getItem('language') || language; } catch {}
    setLanguage(language);
});
