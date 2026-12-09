import {beforeEach, describe, expect, it} from 'vitest';
import {TranslationDomService} from './translation-dom.service';
import {extractParagraphs, TRANSLATION_BLOCK_CLASS} from './paragraph-text.util';

describe('TranslationDomService', () => {
  let service: TranslationDomService;
  let doc: Document;

  beforeEach(() => {
    service = new TranslationDomService();
    doc = document.implementation.createHTMLDocument('book');
  });

  it('appends the translation block as the last child without touching existing nodes', () => {
    doc.body.innerHTML = '<p>Hello world</p>';
    const paragraph = doc.querySelector('p')!;
    const originalChildren = Array.from(paragraph.childNodes);
    const [extraction] = extractParagraphs(doc);

    service.setTranslation(extraction, 'Привет мир');

    const block = paragraph.lastElementChild!;
    expect(block.classList.contains(TRANSLATION_BLOCK_CLASS)).toBe(true);
    expect(block.textContent).toBe('Привет мир');
    originalChildren.forEach((node, index) => expect(paragraph.childNodes[index]).toBe(node));
    expect(paragraph.childNodes).toHaveLength(originalChildren.length + 1);
  });

  it('updates an existing block instead of duplicating it', () => {
    doc.body.innerHTML = '<p>Hello</p>';
    const [extraction] = extractParagraphs(doc);

    service.setTranslation(extraction, 'Привет');
    service.setTranslation(extraction, 'Здравствуй');

    expect(doc.querySelectorAll(`.${TRANSLATION_BLOCK_CLASS}`)).toHaveLength(1);
    expect(doc.querySelector(`.${TRANSLATION_BLOCK_CLASS}`)!.textContent).toBe('Здравствуй');
  });

  it('keeps the word alignment for later tap lookup', () => {
    doc.body.innerHTML = '<p>Hello world</p>';
    const [extraction] = extractParagraphs(doc);

    service.setTranslation(extraction, 'Привет мир', {
      sourceWords: [
        {id: 0, start: 0, end: 5, text: 'Hello'},
        {id: 1, start: 6, end: 11, text: 'world'},
      ],
      segments: [
        {text: 'Привет ', sourceId: 0},
        {text: 'мир', sourceId: 1},
      ],
    });

    const translated = service.getParagraph(extraction.element);

    expect(translated?.alignment?.sourceWords).toHaveLength(2);
    expect(translated?.alignment?.sourceWords[1]).toEqual({id: 1, start: 6, end: 11, text: 'world'});
  });

  it('hides translations without removing them', () => {
    doc.body.innerHTML = '<p>Hello</p>';
    const [extraction] = extractParagraphs(doc);
    service.setTranslation(extraction, 'Привет');

    service.setVisible(doc, false);

    expect(doc.documentElement.classList.contains('grimmory-translations-hidden')).toBe(true);
    expect(doc.querySelector(`.${TRANSLATION_BLOCK_CLASS}`)).not.toBeNull();
  });

  it('prevents selecting the inserted translation text', () => {
    doc.body.innerHTML = '<p>Hello</p>';
    const [extraction] = extractParagraphs(doc);
    service.setTranslation(extraction, 'Привет');

    const styles = doc.getElementById('grimmory-translation-styles')?.textContent ?? '';

    expect(styles).toContain('user-select: none !important');
    expect(styles).toContain('-webkit-user-select: none !important');
  });

  it('removes only the registered translation block and keeps the source text', () => {
    doc.body.innerHTML = '<p>Hello world</p><p>Second</p>';
    const [extraction, other] = extractParagraphs(doc);
    const sourceNode = extraction.element.firstChild;
    service.setTranslation(extraction, 'Привет мир');
    service.setTranslation(other, 'Второй');

    service.removeTranslation(extraction.element);

    expect(extraction.element.querySelector(`.${TRANSLATION_BLOCK_CLASS}`)).toBeNull();
    expect(extraction.element.firstChild).toBe(sourceNode);
    expect(service.getParagraph(extraction.element)).toBeNull();
    expect(other.element.querySelector(`.${TRANSLATION_BLOCK_CLASS}`)?.textContent).toBe('Второй');
  });

  it('ignores repeated removal and unregistered elements', () => {
    doc.body.innerHTML = '<p>Hello</p><p>Second</p>';
    const [extraction, other] = extractParagraphs(doc);
    service.setTranslation(extraction, 'Привет');

    service.removeTranslation(extraction.element);
    service.removeTranslation(extraction.element);
    service.removeTranslation(other.element);

    expect(doc.querySelectorAll(`.${TRANSLATION_BLOCK_CLASS}`)).toHaveLength(0);
    expect(service.getParagraph(extraction.element)).toBeNull();
  });

  it('forces the word highlight over the reader theme background rule', () => {
    doc.body.innerHTML = '<p>Hello</p>';
    const [extraction] = extractParagraphs(doc);
    service.setTranslation(extraction, 'Привет');

    const styles = doc.getElementById('grimmory-translation-styles')?.textContent ?? '';

    expect(styles).toMatch(/grimmory-translation-word-active[^}]*background-color:[^;]+!important/s);
    expect(styles).toMatch(/grimmory-translation[^}]*opacity: 1 !important/s);
  });

  it('injects the stylesheet only once', () => {
    service.setVisible(doc, true);
    service.setVisible(doc, false);

    expect(doc.querySelectorAll('#grimmory-translation-styles')).toHaveLength(1);
  });
});
