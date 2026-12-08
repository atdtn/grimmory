import {beforeEach, describe, expect, it} from 'vitest';
import {extractParagraphs, rangeForOffsets, TRANSLATION_BLOCK_CLASS} from './paragraph-text.util';

describe('paragraph-text.util', () => {
  let doc: Document;

  beforeEach(() => {
    doc = document.implementation.createHTMLDocument('book');
  });

  it('extracts paragraph text across inline elements', () => {
    doc.body.innerHTML = '<p>Hello <em>brave</em> world</p>';

    const [paragraph] = extractParagraphs(doc);

    expect(paragraph.text).toBe('Hello brave world');
    expect(paragraph.element.tagName).toBe('P');
  });

  it('skips translation blocks and empty paragraphs', () => {
    doc.body.innerHTML = `
      <p>Keep me</p>
      <p>  </p>
      <p>Body <span class="${TRANSLATION_BLOCK_CLASS}">Перевод</span></p>
    `;

    const paragraphs = extractParagraphs(doc);

    expect(paragraphs).toHaveLength(2);
    expect(paragraphs[0].text).toBe('Keep me');
    expect(paragraphs[1].text).toBe('Body');
  });

  it('translates only the innermost block in nested markup', () => {
    doc.body.innerHTML = '<blockquote><p>A</p></blockquote><ul><li><p>B</p></li></ul>';

    const paragraphs = extractParagraphs(doc);

    expect(paragraphs.map(paragraph => paragraph.text)).toEqual(['A', 'B']);
    expect(paragraphs.map(paragraph => paragraph.element.tagName)).toEqual(['P', 'P']);
  });

  it('skips a mixed list item whose text wraps a nested list', () => {
    doc.body.innerHTML = '<ul><li>Outer<ul><li>Inner</li></ul></li></ul>';

    const paragraphs = extractParagraphs(doc);

    expect(paragraphs.map(paragraph => paragraph.text)).toEqual(['Inner']);
  });

  it('turns line breaks into newlines', () => {
    doc.body.innerHTML = '<p>First<br>Second</p>';

    const [paragraph] = extractParagraphs(doc);

    expect(paragraph.text).toBe('First\nSecond');
  });

  it('maps offsets inside inline elements back to their text nodes', () => {
    doc.body.innerHTML = '<p>Hello <em>brave</em> world</p>';

    const [paragraph] = extractParagraphs(doc);

    expect(rangeForOffsets(paragraph, 6, 11)?.toString()).toBe('brave');
  });

  it('maps an offset range spanning several inline text nodes', () => {
    doc.body.innerHTML = '<p>Hello <em>brave</em> world</p>';

    const [paragraph] = extractParagraphs(doc);

    expect(rangeForOffsets(paragraph, 0, 11)?.toString()).toBe('Hello brave');
  });

  it('maps trimmed offsets back to text node ranges', () => {
    doc.body.innerHTML = '<p>  Hello world  </p>';

    const [paragraph] = extractParagraphs(doc);
    const range = rangeForOffsets(paragraph, 0, 5);

    expect(paragraph.text).toBe('Hello world');
    expect(range?.toString()).toBe('Hello');
  });

  it('returns null for out-of-bounds ranges', () => {
    doc.body.innerHTML = '<p>Hi</p>';
    const [paragraph] = extractParagraphs(doc);

    expect(rangeForOffsets(paragraph, 5, 10)).toBeNull();
  });
});
