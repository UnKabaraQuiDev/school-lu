(() => {
    const form = document.getElementById('issue-form');
    const {kind, message, comment} = form.elements;
    const button = form.querySelector('button');
    const error = document.getElementById('report-error');
    const explanation = document.getElementById('explanation');
    const reference = new URLSearchParams(location.search).get('reference') || '/report.html';
    document.getElementById('reference').textContent = reference;

    function describe() {
        message.required = kind.value === 'OTHER';
        if (kind.value) {
            setLabel(explanation, 'report.help.' + kind.value);
        } else {
            delete explanation.dataset.i18n;
            explanation.textContent = '';
        }
    }

    kind.addEventListener('change', describe);
    window.addEventListener('pageshow', describe);
    form.addEventListener('submit', async event => {
        event.preventDefault();
        if (button.disabled) return;
        error.classList.add('hidden');
        const report = {reference, kind: kind.value, message: message.value.trim(), comment: comment.value.trim()};
        if (message.required && !report.message) {
            message.focus();
            setLabel(error, 'report.help.OTHER');
            error.classList.remove('hidden');
            return;
        }
        button.disabled = true;
        setLabel(button, 'report.sending');
        try {
            await initCsrf();
            const receipt = await postJSON('issues', report);
            document.getElementById('report-id').textContent = '#' + receipt.id;
            form.hidden = true;
            document.getElementById('receipt').classList.remove('hidden');
        } catch (failure) {
            setLabel(error, failure.status === 429 ? 'report.limit' : 'report.failed');
            error.classList.remove('hidden');
            button.disabled = false;
            setLabel(button, 'report.submit');
        }
    });
})();
