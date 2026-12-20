const neutral = Object.fromEntries([50,100,200,300,400,500,600,700,800,900].map(
    level => [level, 'rgb(var(--neutral-' + level + ') / <alpha-value>)']
))

module.exports = {
    content: ['./*.html', './learn/*.html', './exam-db/*.template.html', './exam-db/all/*.template.html', './js/*.js'],
    // Utility classes used by the Java generators, independent of the generated HTML.
    safelist: 'overflow-x-auto w-full min-w-full text-left text-center text-sm border-collapse border-b last:border-b-0 bg-gray-50 hover:bg-gray-50 px-3 py-2 px-4 py-3 font-medium underline whitespace-nowrap flex flex-wrap gap-2'.split(' '),
    theme: {
        extend: {
            colors: { gray: neutral, slate: neutral, surface: 'rgb(var(--surface) / <alpha-value>)' }
        }
    }
}
