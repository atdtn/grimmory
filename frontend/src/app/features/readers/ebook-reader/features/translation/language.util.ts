export function isLikelyTargetLanguage(text: string, target = 'RU'): boolean {
  const letters = text.match(/\p{L}/gu) ?? [];
  if (letters.length === 0) {
    return false;
  }
  if (target === 'RU') {
    const cyrillic = letters.filter(letter => /[\u0400-\u04FF]/.test(letter)).length;
    return cyrillic / letters.length > 0.6;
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
