import {describe, expect, it} from 'vitest';
import {bookMatchesTargetLanguage, isLikelyTargetLanguage} from './language.util';

describe('language.util', () => {
  it('detects Russian text by script', () => {
    expect(isLikelyTargetLanguage('Это уже русский текст')).toBe(true);
    expect(isLikelyTargetLanguage('This is English text')).toBe(false);
  });

  it('treats mostly-Latin mixed text as foreign', () => {
    expect(isLikelyTargetLanguage('Grimmory is a library для чтения')).toBe(false);
  });

  it('treats other Cyrillic languages as foreign', () => {
    expect(isLikelyTargetLanguage('Це вже інший текст')).toBe(false); // Ukrainian
    expect(isLikelyTargetLanguage('Гэта беларускі тэкст і ўсё')).toBe(false); // Belarusian
    expect(isLikelyTargetLanguage('Ово је српски језик')).toBe(false); // Serbian
    expect(isLikelyTargetLanguage('Қазақ тілі')).toBe(false); // Kazakh
    expect(isLikelyTargetLanguage('Ёлка и ещё что-то')).toBe(true);
  });

  it('recognizes Russian book metadata', () => {
    expect(bookMatchesTargetLanguage('ru')).toBe(true);
    expect(bookMatchesTargetLanguage('ru-RU')).toBe(true);
    expect(bookMatchesTargetLanguage('Russian')).toBe(true);
    expect(bookMatchesTargetLanguage('en')).toBe(false);
    expect(bookMatchesTargetLanguage(null)).toBe(false);
  });
});
