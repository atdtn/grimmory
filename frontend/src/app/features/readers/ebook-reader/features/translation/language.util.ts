// Cyrillic letters outside the modern Russian alphabet (А–я, Ё, ё): Ukrainian і/ї/є/ґ,
// Belarusian ў, Serbian and Macedonian ј/љ/њ/ђ/ћ/џ, Kazakh ә/ғ/қ and so on. Their presence
// means the text is another Cyrillic language that still needs translating into Russian.
const NON_RUSSIAN_CYRILLIC = /[\u0400\u0402-\u040F\u0450\u0452-\u045F\u0460-\u04FF]/u;

export function isLikelyTargetLanguage(text: string, target = 'RU'): boolean {
  const letters = text.match(/\p{L}/gu) ?? [];
  if (letters.length === 0) {
    return false;
  }
  if (target === 'RU') {
    const cyrillic = letters.filter(letter => /[\u0400-\u04FF]/.test(letter)).length;
    return cyrillic / letters.length > 0.6 && !NON_RUSSIAN_CYRILLIC.test(text);
  }
  return false;
}

export function bookMatchesTargetLanguage(language: string | null | undefined, target = 'RU'): boolean {
  if (!language) {
    return false;
  }
  const normalized = language.trim().toLowerCase();
  if (target === 'RU') {
    return normalized === 'ru' || normalized.startsWith('ru-')
      || normalized === 'russian' || normalized === 'русский';
  }
  return normalized === target.toLowerCase();
}
