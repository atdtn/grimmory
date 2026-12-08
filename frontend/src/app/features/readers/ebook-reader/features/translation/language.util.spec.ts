import {describe, expect, it} from 'vitest';
import {bookMatchesTargetLanguage, isLikelyTargetLanguage} from './language.util';

describe('language.util', () => {
  it('detects Russian text by script', () => {
    expect(isLikelyTargetLanguage('Это уже русский текст')).toBe(true);
    expect(isLikelyTargetLanguage('This is English text')).toBe(false);
  });

  it('treats mostly-Latin mixed text as foreign', () => {
    expect(isLikelyTargetLanguage('Grimmory — это библиотека для чтения')).toBe(false);
  });

  it('recognizes Russian book metadata', () => {
    expect(bookMatchesTargetLanguage('ru')).toBe(true);
    expect(bookMatchesTargetLanguage('ru-RU')).toBe(true);
    expect(bookMatchesTargetLanguage('Russian')).toBe(true);
    expect(bookMatchesTargetLanguage('en')).toBe(false);
    expect(bookMatchesTargetLanguage(null)).toBe(false);
  });
});
