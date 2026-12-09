import {TestBed} from '@angular/core/testing';
import {beforeEach, describe, expect, it, vi} from 'vitest';
import type {Mock} from 'vitest';

import {ReaderAnnotationService} from '../annotations/annotation-renderer.service';
import {TranslationAlignment} from './translation-api.service';
import {TranslationDomService, TRANSLATION_WORD_ACTIVE_CLASS, TranslatedParagraph} from './translation-dom.service';
import {extractParagraphs} from './paragraph-text.util';
import {ParagraphTranslator, ReaderWordAlignmentService, TRANSLATION_WORD_HIGHLIGHT_COLOR, WordHighlightView} from './word-alignment.service';

describe('ReaderWordAlignmentService', () => {
  const alignment: TranslationAlignment = {
    sourceWords: [
      {id: 0, start: 0, end: 5, text: 'Hello'},
      {id: 1, start: 6, end: 11, text: 'brave'},
      {id: 2, start: 12, end: 17, text: 'world'},
    ],
    segments: [
      {text: 'Привет ', sourceId: 0},
      {text: 'храбрый', sourceId: 1},
      {text: ' мир', sourceId: 2},
    ],
  };

  let service: ReaderWordAlignmentService;
  let dom: TranslationDomService;
  let annotations: ReaderAnnotationService;
  let doc: Document;
  let translate: Mock<ParagraphTranslator>;
  let view: {
    getCFI: Mock<(index: number, range: Range) => string | null>;
    addAnnotation: Mock<(annotation: { value: string }) => void>;
    deleteAnnotation: Mock<(annotation: { value: string }) => void>;
  };

  function installCaretRangeAt(node: Node, offset: number): void {
    const range = doc.createRange();
    range.setStart(node, offset);
    range.collapse(true);
    Object.defineProperty(doc, 'caretRangeFromPoint', {
      value: () => range,
      configurable: true,
    });
  }

  function translatedParagraph(paragraphAlignment: TranslationAlignment | null = alignment): HTMLElement {
    doc.body.innerHTML = '<p>Hello brave world</p>';
    const [extraction] = extractParagraphs(doc);
    dom.setTranslation(extraction, 'Привет храбрый мир', paragraphAlignment);
    return extraction.element;
  }

  function deferredTranslation(): {
    promise: Promise<TranslatedParagraph | null>;
    resolve: (translated: TranslatedParagraph | null) => void;
  } {
    let resolve!: (translated: TranslatedParagraph | null) => void;
    const promise = new Promise<TranslatedParagraph | null>(resolved => {
      resolve = resolved;
    });
    return {promise, resolve};
  }

  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [ReaderWordAlignmentService, TranslationDomService, ReaderAnnotationService],
    });
    service = TestBed.inject(ReaderWordAlignmentService);
    dom = TestBed.inject(TranslationDomService);
    annotations = TestBed.inject(ReaderAnnotationService);
    doc = document.implementation.createHTMLDocument('book');
    Object.defineProperty(doc, 'isConnected', {value: true, configurable: true});
    translate = vi.fn<ParagraphTranslator>(() => Promise.resolve(null));
    view = {
      getCFI: vi.fn<(index: number, range: Range) => string | null>(() => 'cfi-word'),
      addAnnotation: vi.fn(),
      deleteAnnotation: vi.fn(),
    };
  });

  it('highlights the source word and the matching translated segment', () => {
    const paragraph = translatedParagraph();
    const textNode = paragraph.firstChild as Text;
    installCaretRangeAt(textNode, 7);

    expect(service.handleTap(doc, 10, 20, 3, view, translate)).toBe(true);

    expect(translate).not.toHaveBeenCalled();
    expect(view.getCFI).toHaveBeenCalledTimes(1);
    const [, range] = view.getCFI.mock.calls[0] as [number, Range];
    expect(range.toString()).toBe('brave');
    expect(annotations.getAnnotationStyle('cfi-word')).toEqual({
      color: TRANSLATION_WORD_HIGHLIGHT_COLOR,
      style: 'highlight',
    });
    expect(view.addAnnotation).toHaveBeenCalledWith({value: 'cfi-word'});
    const span = paragraph.querySelector<HTMLElement>('[data-source-word-id="1"]')!;
    expect(span.classList.contains(TRANSLATION_WORD_ACTIVE_CLASS)).toBe(true);
  });

  it('maps a tap on a translated segment back to the source word', () => {
    const paragraph = translatedParagraph();
    const span = paragraph.querySelector<HTMLElement>('[data-source-word-id="2"]')!;
    installCaretRangeAt(span.firstChild!, 2);

    expect(service.handleTap(doc, 10, 20, 0, view, translate)).toBe(true);

    const [, range] = view.getCFI.mock.calls[0] as [number, Range];
    expect(range.toString()).toBe('world');
    expect(span.classList.contains(TRANSLATION_WORD_ACTIVE_CLASS)).toBe(true);
  });

  it('clears the previous pair when the next tap misses every word', () => {
    const paragraph = translatedParagraph();
    installCaretRangeAt(paragraph.firstChild as Text, 7);
    service.handleTap(doc, 10, 20, 0, view, translate);
    const span = paragraph.querySelector<HTMLElement>('[data-source-word-id="1"]')!;

    doc.body.insertAdjacentHTML('beforeend', '<p>Plain paragraph</p>');
    installCaretRangeAt(doc.querySelectorAll('p')[1].firstChild as Text, 2);

    expect(service.handleTap(doc, 10, 20, 0, view, translate)).toBe(true);

    expect(translate).toHaveBeenCalled();
    expect(view.deleteAnnotation).toHaveBeenCalledWith({value: 'cfi-word'});
    expect(annotations.getAnnotationStyle('cfi-word')).toBeUndefined();
    expect(span.classList.contains(TRANSLATION_WORD_ACTIVE_CLASS)).toBe(false);
  });

  it('leaves a page-turn zone tap on untranslated text to navigation', () => {
    doc.body.innerHTML = '<p>Plain paragraph</p>';
    installCaretRangeAt(doc.querySelector('p')!.firstChild as Text, 2);
    const noop = () => undefined;

    expect(service.handleTap(doc, 10, 20, 0, view, translate, noop, noop, false)).toBe(false);

    expect(translate).not.toHaveBeenCalled();
  });

  it('keeps a translated paragraph interactive in a page-turn zone', () => {
    const paragraph = translatedParagraph();
    installCaretRangeAt(paragraph.firstChild as Text, 7);
    const noop = () => undefined;

    expect(service.handleTap(doc, 10, 20, 0, view, translate, noop, noop, false)).toBe(true);

    expect(translate).not.toHaveBeenCalled();
    const span = paragraph.querySelector<HTMLElement>('[data-source-word-id="1"]')!;
    expect(span.classList.contains(TRANSLATION_WORD_ACTIVE_CLASS)).toBe(true);
  });

  it('ignores taps while translations are hidden and clears the previous pair', () => {
    const paragraph = translatedParagraph();
    installCaretRangeAt(paragraph.firstChild as Text, 7);
    service.handleTap(doc, 10, 20, 0, view, translate);
    view.addAnnotation.mockClear();

    dom.setVisible(doc, false);

    expect(service.handleTap(doc, 10, 20, 0, view, translate)).toBe(false);
    expect(view.addAnnotation).not.toHaveBeenCalled();
    expect(view.deleteAnnotation).toHaveBeenCalledWith({value: 'cfi-word'});
  });

  it('requests the paragraph when an existing translation has no alignment', () => {
    const paragraph = translatedParagraph(null);
    installCaretRangeAt(paragraph.firstChild as Text, 2);

    expect(service.handleTap(doc, 10, 20, 0, view, translate)).toBe(true);
    expect(translate).toHaveBeenCalled();
    expect(view.addAnnotation).not.toHaveBeenCalled();
  });

  it('falls back to caretPositionFromPoint when caretRangeFromPoint is unavailable', () => {
    const paragraph = translatedParagraph();
    const textNode = paragraph.firstChild as Text;
    Object.defineProperty(doc, 'caretPositionFromPoint', {
      value: () => ({offsetNode: textNode, offset: 7}),
      configurable: true,
    });

    expect(service.handleTap(doc, 10, 20, 0, view, translate)).toBe(true);
    const [, range] = view.getCFI.mock.calls[0] as [number, Range];
    expect(range.toString()).toBe('brave');
  });

  it('leaves a saved annotation that shares the word CFI untouched', () => {
    const paragraph = translatedParagraph();
    const savedView = {addAnnotation: vi.fn(), deleteAnnotation: vi.fn(), showAnnotation: vi.fn()};
    annotations.addAnnotation(savedView, {value: 'cfi-word', color: '#f97316', style: 'underline'});

    installCaretRangeAt(paragraph.firstChild as Text, 7);
    expect(service.handleTap(doc, 10, 20, 0, view, translate)).toBe(true);

    expect(view.addAnnotation).not.toHaveBeenCalled();
    expect(annotations.getAnnotationStyle('cfi-word')).toEqual({color: '#f97316', style: 'underline'});
    const span = paragraph.querySelector<HTMLElement>('[data-source-word-id="1"]')!;
    expect(span.classList.contains(TRANSLATION_WORD_ACTIVE_CLASS)).toBe(true);

    doc.body.insertAdjacentHTML('beforeend', '<p>Plain paragraph</p>');
    installCaretRangeAt(doc.querySelectorAll('p')[1].firstChild as Text, 2);
    expect(service.handleTap(doc, 10, 20, 0, view, translate)).toBe(true);

    expect(view.deleteAnnotation).not.toHaveBeenCalled();
    expect(annotations.getAnnotationStyle('cfi-word')).toEqual({color: '#f97316', style: 'underline'});
    expect(span.classList.contains(TRANSLATION_WORD_ACTIVE_CLASS)).toBe(false);
  });

  it('highlights every source word covered by a selection and their segments', () => {
    const paragraph = translatedParagraph();
    const textNode = paragraph.firstChild as Text;
    const range = doc.createRange();
    range.setStart(textNode, 0);
    range.setEnd(textNode, 11);

    expect(service.handleSelection(doc, range, 0, view)).toBe(true);

    expect(view.getCFI).not.toHaveBeenCalled();
    expect(view.addAnnotation).not.toHaveBeenCalled();
    expect(paragraph.querySelector<HTMLElement>('[data-source-word-id="0"]')!
      .classList.contains(TRANSLATION_WORD_ACTIVE_CLASS)).toBe(true);
    expect(paragraph.querySelector<HTMLElement>('[data-source-word-id="1"]')!
      .classList.contains(TRANSLATION_WORD_ACTIVE_CLASS)).toBe(true);
    expect(paragraph.querySelector<HTMLElement>('[data-source-word-id="2"]')!
      .classList.contains(TRANSLATION_WORD_ACTIVE_CLASS)).toBe(false);
  });

  it('maps a selection that starts inside an inline element', () => {
    doc.body.innerHTML = '<p>Hello <em>brave</em> world</p>';
    const [extraction] = extractParagraphs(doc);
    dom.setTranslation(extraction, 'Привет храбрый мир', alignment);
    const em = extraction.element.querySelector('em')!;
    const range = doc.createRange();
    range.setStart(em.firstChild!, 0);
    range.setEnd(em.firstChild!, 5);

    expect(service.handleSelection(doc, range, 0, view)).toBe(true);

    expect(view.getCFI).not.toHaveBeenCalled();
    expect(extraction.element.querySelector<HTMLElement>('[data-source-word-id="1"]')!
      .classList.contains(TRANSLATION_WORD_ACTIVE_CLASS)).toBe(true);
  });

  it('maps selection offsets anchored to the paragraph element', () => {
    doc.body.innerHTML = '<p>Hello <em>brave</em> world</p>';
    const [extraction] = extractParagraphs(doc);
    dom.setTranslation(extraction, 'Привет храбрый мир', alignment);
    const paragraph = extraction.element;
    const range = doc.createRange();
    range.setStart(paragraph, 1);
    range.setEnd(paragraph, 3);

    expect(service.handleSelection(doc, range, 0, view)).toBe(true);

    expect(extraction.element.querySelector<HTMLElement>('[data-source-word-id="1"]')!
      .classList.contains(TRANSLATION_WORD_ACTIVE_CLASS)).toBe(true);
    expect(extraction.element.querySelector<HTMLElement>('[data-source-word-id="2"]')!
      .classList.contains(TRANSLATION_WORD_ACTIVE_CLASS)).toBe(true);
  });

  it('maps a selection inside the translated text back to source words', () => {
    const paragraph = translatedParagraph();
    const span = paragraph.querySelector<HTMLElement>('[data-source-word-id="2"]')!;
    const range = doc.createRange();
    range.setStart(span.firstChild!, 0);
    range.setEnd(span.firstChild!, 3);

    expect(service.handleSelection(doc, range, 0, view)).toBe(true);

    expect(view.addAnnotation).not.toHaveBeenCalled();
    expect(span.classList.contains(TRANSLATION_WORD_ACTIVE_CLASS)).toBe(true);
  });

  it('keeps a note created from the selected word when the selection clears', () => {
    const paragraph = translatedParagraph();
    const textNode = paragraph.firstChild as Text;
    const range = doc.createRange();
    range.setStart(textNode, 6);
    range.setEnd(textNode, 11);
    service.handleSelection(doc, range, 0, view);

    const savedView = {addAnnotation: vi.fn(), deleteAnnotation: vi.fn(), showAnnotation: vi.fn()};
    annotations.addAnnotation(savedView, {value: 'cfi-word', color: '#f97316', style: 'underline'});

    service.clear();

    expect(annotations.getAnnotationStyle('cfi-word')).toEqual({color: '#f97316', style: 'underline'});
    expect(view.deleteAnnotation).not.toHaveBeenCalled();
  });

  it('keeps a note created on the hovered word when the hover clears', () => {
    const paragraph = translatedParagraph();
    installCaretRangeAt(paragraph.firstChild as Text, 7);
    service.handleHover(doc, 10, 20, 0, view);

    const savedView = {addAnnotation: vi.fn(), deleteAnnotation: vi.fn(), showAnnotation: vi.fn()};
    annotations.addAnnotation(savedView, {value: 'cfi-word', color: '#f97316', style: 'underline'});

    service.clear();

    expect(annotations.getAnnotationStyle('cfi-word')).toEqual({color: '#f97316', style: 'underline'});
    expect(view.deleteAnnotation).not.toHaveBeenCalled();
  });

  it('keeps the pinned pair when a selection misses translated paragraphs', () => {
    const paragraph = translatedParagraph();
    installCaretRangeAt(paragraph.firstChild as Text, 7);
    service.handleTap(doc, 10, 20, 0, view, translate);
    view.deleteAnnotation.mockClear();

    doc.body.insertAdjacentHTML('beforeend', '<p>Plain paragraph</p>');
    const plainText = doc.querySelectorAll('p')[1].firstChild as Text;
    const range = doc.createRange();
    range.setStart(plainText, 0);
    range.setEnd(plainText, 4);

    expect(service.handleSelection(doc, range, 0, view)).toBe(false);
    expect(view.deleteAnnotation).not.toHaveBeenCalled();
  });

  it('keeps a tapped pair while the pointer hovers another word', () => {
    const paragraph = translatedParagraph();
    const textNode = paragraph.firstChild as Text;
    installCaretRangeAt(textNode, 7);
    expect(service.handleTap(doc, 10, 20, 0, view, translate)).toBe(true);
    view.addAnnotation.mockClear();
    view.deleteAnnotation.mockClear();

    installCaretRangeAt(textNode, 2);
    service.handleHover(doc, 30, 20, 0, view);

    expect(view.deleteAnnotation).not.toHaveBeenCalled();
    expect(view.addAnnotation).not.toHaveBeenCalled();
    expect(paragraph.querySelector<HTMLElement>('[data-source-word-id="1"]')!
      .classList.contains(TRANSLATION_WORD_ACTIVE_CLASS)).toBe(true);
    expect(paragraph.querySelector<HTMLElement>('[data-source-word-id="0"]')!
      .classList.contains(TRANSLATION_WORD_ACTIVE_CLASS)).toBe(false);
  });

  it('keeps a tapped pair while the pointer leaves every word', () => {
    const paragraph = translatedParagraph();
    installCaretRangeAt(paragraph.firstChild as Text, 7);
    expect(service.handleTap(doc, 10, 20, 0, view, translate)).toBe(true);
    view.deleteAnnotation.mockClear();

    Object.defineProperty(doc, 'caretRangeFromPoint', {value: () => null, configurable: true});
    service.handleHover(doc, 30, 20, 0, view);

    expect(view.deleteAnnotation).not.toHaveBeenCalled();
    expect(paragraph.querySelector<HTMLElement>('[data-source-word-id="1"]')!
      .classList.contains(TRANSLATION_WORD_ACTIVE_CLASS)).toBe(true);
  });

  it('clears a tapped pair on request', () => {
    const paragraph = translatedParagraph();
    installCaretRangeAt(paragraph.firstChild as Text, 7);
    service.handleTap(doc, 10, 20, 0, view, translate);

    service.clear();

    expect(view.deleteAnnotation).toHaveBeenCalledWith({value: 'cfi-word'});
    expect(paragraph.querySelector<HTMLElement>('[data-source-word-id="1"]')!
      .classList.contains(TRANSLATION_WORD_ACTIVE_CLASS)).toBe(false);
  });

  it('reuses the same hover pair and replaces it when the pointer moves', () => {
    const paragraph = translatedParagraph();
    const textNode = paragraph.firstChild as Text;
    installCaretRangeAt(textNode, 7);

    service.handleHover(doc, 10, 20, 0, view);
    service.handleHover(doc, 10, 20, 0, view);

    expect(view.addAnnotation).toHaveBeenCalledTimes(1);

    installCaretRangeAt(textNode, 2);
    service.handleHover(doc, 10, 20, 0, view);

    expect(view.deleteAnnotation).toHaveBeenCalledWith({value: 'cfi-word'});
    expect(view.addAnnotation).toHaveBeenCalledTimes(2);
  });

  it('translates a tapped source word and highlights the pair after the response', async () => {
    doc.body.innerHTML = '<p>Hello brave world</p>';
    const [extraction] = extractParagraphs(doc);
    installCaretRangeAt(extraction.element.firstChild as Text, 7);
    const deferred = deferredTranslation();
    translate.mockReturnValueOnce(deferred.promise);

    expect(service.handleTap(doc, 10, 20, 0, view, translate)).toBe(true);
    expect(translate).toHaveBeenCalledWith(extraction);
    expect(view.addAnnotation).not.toHaveBeenCalled();

    const translated = dom.setTranslation(extraction, 'Привет храбрый мир', alignment);
    deferred.resolve(translated);
    await deferred.promise;
    await Promise.resolve();

    const [, range] = view.getCFI.mock.calls[0] as [number, Range];
    expect(range.toString()).toBe('brave');
    expect(view.addAnnotation).toHaveBeenCalledWith({value: 'cfi-word'});
    expect(extraction.element.querySelector<HTMLElement>('[data-source-word-id="1"]')!
      .classList.contains(TRANSLATION_WORD_ACTIVE_CLASS)).toBe(true);
  });

  it('still highlights a pending tap after the layout moved', async () => {
    doc.body.innerHTML = '<p>Hello brave world</p>';
    const [extraction] = extractParagraphs(doc);
    const deferred = deferredTranslation();
    translate.mockReturnValueOnce(deferred.promise);
    installCaretRangeAt(extraction.element.firstChild as Text, 7);

    expect(service.handleTap(doc, 10, 20, 0, view, translate)).toBe(true);

    Object.defineProperty(Range.prototype, 'getClientRects', {
      value: () => [new DOMRect(1000, 1000, 10, 10)],
      configurable: true,
    });
    try {
      deferred.resolve(dom.setTranslation(extraction, 'Привет храбрый мир', alignment));
      await deferred.promise;
      await Promise.resolve();

      expect(view.addAnnotation).toHaveBeenCalledWith({value: 'cfi-word'});
    } finally {
      Reflect.deleteProperty(Range.prototype, 'getClientRects');
    }
  });

  it('resolves a tap at the word end boundary after the response', async () => {
    doc.body.innerHTML = '<p>Hello brave</p>';
    const [extraction] = extractParagraphs(doc);
    installCaretRangeAt(extraction.element.firstChild as Text, 11);
    const deferred = deferredTranslation();
    translate.mockReturnValueOnce(deferred.promise);

    service.handleTap(doc, 10, 20, 0, view, translate);
    deferred.resolve(dom.setTranslation(extraction, 'Привет храбрый мир', alignment));
    await deferred.promise;
    await Promise.resolve();

    const [, range] = view.getCFI.mock.calls[0] as [number, Range];
    expect(range.toString()).toBe('brave');
  });

  it('leaves whitespace and punctuation taps to page navigation', () => {
    doc.body.innerHTML = '<p>Hello, brave world</p>';
    const [extraction] = extractParagraphs(doc);
    const textNode = extraction.element.firstChild as Text;

    installCaretRangeAt(textNode, 5);
    expect(service.handleTap(doc, 10, 20, 0, view, translate)).toBe(false);

    installCaretRangeAt(textNode, 6);
    expect(service.handleTap(doc, 10, 20, 0, view, translate)).toBe(false);

    expect(translate).not.toHaveBeenCalled();
    expect(view.addAnnotation).not.toHaveBeenCalled();
  });

  it('applies only the latest of two pending taps', async () => {
    doc.body.innerHTML = '<p>Alpha beta</p><p>Gamma delta</p>';
    const [first, second] = extractParagraphs(doc);
    const firstDeferred = deferredTranslation();
    const secondDeferred = deferredTranslation();
    translate
      .mockReturnValueOnce(firstDeferred.promise)
      .mockReturnValueOnce(secondDeferred.promise);

    installCaretRangeAt(first.element.firstChild as Text, 8);
    expect(service.handleTap(doc, 10, 20, 0, view, translate)).toBe(true);

    installCaretRangeAt(second.element.firstChild as Text, 8);
    expect(service.handleTap(doc, 10, 20, 0, view, translate)).toBe(true);

    const translatedSecond = dom.setTranslation(second, 'Гамма дельта', {
      sourceWords: [
        {id: 0, start: 0, end: 5, text: 'Gamma'},
        {id: 1, start: 6, end: 11, text: 'delta'},
      ],
      segments: [
        {text: 'Гамма ', sourceId: 0},
        {text: 'дельта', sourceId: 1},
      ],
    });
    secondDeferred.resolve(translatedSecond);
    await secondDeferred.promise;
    await Promise.resolve();

    const translatedFirst = dom.setTranslation(first, 'Альфа бета', {
      sourceWords: [
        {id: 0, start: 0, end: 5, text: 'Alpha'},
        {id: 1, start: 6, end: 10, text: 'beta'},
      ],
      segments: [
        {text: 'Альфа ', sourceId: 0},
        {text: 'бета', sourceId: 1},
      ],
    });
    firstDeferred.resolve(translatedFirst);
    await firstDeferred.promise;
    await Promise.resolve();

    expect(view.addAnnotation).toHaveBeenCalledTimes(1);
    const [, range] = view.getCFI.mock.calls[0] as [number, Range];
    expect(range.toString()).toBe('delta');
    expect(second.element.querySelector<HTMLElement>('[data-source-word-id="1"]')!
      .classList.contains(TRANSLATION_WORD_ACTIVE_CLASS)).toBe(true);
    expect(first.element.querySelector<HTMLElement>('[data-source-word-id="1"]')!
      .classList.contains(TRANSLATION_WORD_ACTIVE_CLASS)).toBe(false);
  });

  it('ignores a pending translation after the highlight is cleared', async () => {
    doc.body.innerHTML = '<p>Hello brave world</p>';
    const [extraction] = extractParagraphs(doc);
    installCaretRangeAt(extraction.element.firstChild as Text, 7);
    const deferred = deferredTranslation();
    translate.mockReturnValueOnce(deferred.promise);

    expect(service.handleTap(doc, 10, 20, 0, view, translate)).toBe(true);
    service.clear();

    deferred.resolve(dom.setTranslation(extraction, 'Привет храбрый мир', alignment));
    await deferred.promise;
    await Promise.resolve();

    expect(view.addAnnotation).not.toHaveBeenCalled();
    expect(extraction.element.querySelector<HTMLElement>('[data-source-word-id="1"]')!
      .classList.contains(TRANSLATION_WORD_ACTIVE_CLASS)).toBe(false);
  });

  it('keeps a translation without alignment visible when the pair cannot be found', async () => {
    doc.body.innerHTML = '<p>Hello brave world</p>';
    const [extraction] = extractParagraphs(doc);
    installCaretRangeAt(extraction.element.firstChild as Text, 7);
    const deferred = deferredTranslation();
    translate.mockReturnValueOnce(deferred.promise);

    expect(service.handleTap(doc, 10, 20, 0, view, translate)).toBe(true);
    deferred.resolve(dom.setTranslation(extraction, 'Привет мир'));
    await deferred.promise;
    await Promise.resolve();

    expect(view.addAnnotation).not.toHaveBeenCalled();
    expect(extraction.element.querySelector('.grimmory-translation')?.textContent).toBe('Привет мир');
  });

  it('does not let hover take over a pending tap', async () => {
    doc.body.innerHTML = '<p>Hello brave world</p>';
    const [extraction] = extractParagraphs(doc);
    const textNode = extraction.element.firstChild as Text;
    const deferred = deferredTranslation();
    translate.mockReturnValueOnce(deferred.promise);

    installCaretRangeAt(textNode, 7);
    service.handleTap(doc, 10, 20, 0, view, translate);

    const translated = dom.setTranslation(extraction, 'Привет храбрый мир', alignment);
    installCaretRangeAt(textNode, 2);
    service.handleHover(doc, 30, 20, 0, view);

    expect(view.addAnnotation).not.toHaveBeenCalled();

    deferred.resolve(translated);
    await deferred.promise;
    await Promise.resolve();

    const [, range] = view.getCFI.mock.calls[0] as [number, Range];
    expect(range.toString()).toBe('brave');
  });

  it('clears a hover preview without touching the pinned tap highlight', () => {
    const paragraph = translatedParagraph();
    const textNode = paragraph.firstChild as Text;
    installCaretRangeAt(textNode, 2);
    service.handleHover(doc, 10, 20, 0, view);

    installCaretRangeAt(textNode, 7);
    service.handleTap(doc, 10, 20, 0, view, translate);
    view.deleteAnnotation.mockClear();

    service.clearPreview();

    expect(view.deleteAnnotation).not.toHaveBeenCalled();
    expect(paragraph.querySelector<HTMLElement>('[data-source-word-id="1"]')!
      .classList.contains(TRANSLATION_WORD_ACTIVE_CLASS)).toBe(true);
  });

  it('clears a hover preview on request', () => {
    const paragraph = translatedParagraph();
    installCaretRangeAt(paragraph.firstChild as Text, 2);
    service.handleHover(doc, 10, 20, 0, view);

    service.clearPreview();

    expect(view.deleteAnnotation).toHaveBeenCalledWith({value: 'cfi-word'});
    expect(paragraph.querySelector<HTMLElement>('[data-source-word-id="0"]')!
      .classList.contains(TRANSLATION_WORD_ACTIVE_CLASS)).toBe(false);
  });

  it('ignores taps outside the word line box', () => {
    const paragraph = translatedParagraph();
    const textNode = paragraph.firstChild as Text;
    Object.defineProperty(Range.prototype, 'getClientRects', {
      value: () => [new DOMRect(0, 0, 120, 20)],
      configurable: true,
    });

    try {
      installCaretRangeAt(textNode, 7);
      expect(service.handleTap(doc, 10, 10, 0, view, translate)).toBe(true);

      installCaretRangeAt(textNode, 2);
      expect(service.handleTap(doc, 400, 10, 0, view, translate)).toBe(false);
    } finally {
      Reflect.deleteProperty(Range.prototype, 'getClientRects');
    }
  });

  it('accepts a tap on the translated segment outside the source word box', () => {
    const paragraph = translatedParagraph();
    const span = paragraph.querySelector<HTMLElement>('[data-source-word-id="2"]')!;
    installCaretRangeAt(span.firstChild as Text, 2);
    Object.defineProperty(Range.prototype, 'getClientRects', {
      value: () => [new DOMRect(0, 0, 10, 10)],
      configurable: true,
    });

    try {
      expect(service.handleTap(doc, 500, 500, 0, view, translate)).toBe(true);
      expect(span.classList.contains(TRANSLATION_WORD_ACTIVE_CLASS)).toBe(true);
    } finally {
      Reflect.deleteProperty(Range.prototype, 'getClientRects');
    }
  });

  it('keeps the pinned pair when a tap misses every word', () => {
    doc.body.innerHTML = '<p>Hello, brave world</p>';
    const [extraction] = extractParagraphs(doc);
    dom.setTranslation(extraction, 'Привет, храбрый мир', {
      sourceWords: [
        {id: 0, start: 0, end: 5, text: 'Hello'},
        {id: 1, start: 7, end: 12, text: 'brave'},
        {id: 2, start: 13, end: 18, text: 'world'},
      ],
      segments: [
        {text: 'Привет, ', sourceId: 0},
        {text: 'храбрый ', sourceId: 1},
        {text: 'мир', sourceId: 2},
      ],
    });
    const textNode = extraction.element.firstChild as Text;
    installCaretRangeAt(textNode, 8);
    expect(service.handleTap(doc, 10, 20, 0, view, translate)).toBe(true);
    view.deleteAnnotation.mockClear();
    const span = extraction.element.querySelector<HTMLElement>('[data-source-word-id="1"]')!;

    installCaretRangeAt(textNode, 6);
    expect(service.handleTap(doc, 10, 20, 0, view, translate)).toBe(false);

    expect(view.deleteAnnotation).not.toHaveBeenCalled();
    expect(span.classList.contains(TRANSLATION_WORD_ACTIVE_CLASS)).toBe(true);
  });

  it('highlights a neighbouring translated segment when DeepL dropped the word tag', () => {
    const paragraph = translatedParagraph({
      sourceWords: [
        {id: 0, start: 0, end: 5, text: 'Hello'},
        {id: 1, start: 6, end: 11, text: 'brave'},
        {id: 2, start: 12, end: 17, text: 'world'},
      ],
      segments: [
        {text: 'Привет храбрый мир', sourceId: 1},
      ],
    });
    installCaretRangeAt(paragraph.firstChild as Text, 13);

    expect(service.handleTap(doc, 10, 20, 0, view, translate)).toBe(true);

    expect(paragraph.querySelector<HTMLElement>('[data-source-word-id="1"]')!
      .classList.contains(TRANSLATION_WORD_ACTIVE_CLASS)).toBe(true);
  });

  it('cancels another pending request when an already translated word is tapped', () => {
    const paragraph = translatedParagraph();
    const cancelPending = vi.fn();
    installCaretRangeAt(paragraph.firstChild as Text, 7);

    expect(service.handleTap(doc, 10, 20, 0, view, translate, vi.fn(), cancelPending)).toBe(true);

    expect(cancelPending).toHaveBeenCalledTimes(1);
  });

  it('picks a single translated segment when two are equally close', () => {
    const paragraph = translatedParagraph({
      sourceWords: [
        {id: 0, start: 0, end: 5, text: 'Hello'},
        {id: 1, start: 6, end: 11, text: 'brave'},
        {id: 2, start: 12, end: 17, text: 'world'},
      ],
      segments: [
        {text: 'Привет ', sourceId: 0},
        {text: 'храбрый ', sourceId: null},
        {text: 'мир', sourceId: 2},
      ],
    });
    installCaretRangeAt(paragraph.firstChild as Text, 7);

    expect(service.handleTap(doc, 10, 20, 0, view, translate)).toBe(true);

    expect(paragraph.querySelector<HTMLElement>('[data-source-word-id="0"]')!
      .classList.contains(TRANSLATION_WORD_ACTIVE_CLASS)).toBe(true);
    expect(paragraph.querySelector<HTMLElement>('[data-source-word-id="2"]')!
      .classList.contains(TRANSLATION_WORD_ACTIVE_CLASS)).toBe(false);
  });

  it('highlights the whole translation when no segment carries a source id', () => {
    const paragraph = translatedParagraph({
      sourceWords: [
        {id: 0, start: 0, end: 5, text: 'Hello'},
        {id: 1, start: 6, end: 11, text: 'brave'},
        {id: 2, start: 12, end: 17, text: 'world'},
      ],
      segments: [
        {text: 'Привет храбрый мир', sourceId: null},
      ],
    });
    const collapse = vi.fn();
    installCaretRangeAt(paragraph.firstChild as Text, 7);

    expect(service.handleTap(doc, 10, 20, 0, view, translate, collapse)).toBe(true);

    const block = paragraph.querySelector<HTMLElement>('.grimmory-translation')!;
    expect(block.classList.contains(TRANSLATION_WORD_ACTIVE_CLASS)).toBe(true);

    installCaretRangeAt(block.firstChild as Text, 2);
    expect(service.handleTap(doc, 10, 20, 0, view, translate, collapse)).toBe(true);

    expect(collapse).toHaveBeenCalledWith(paragraph);
  });

  it('collapses the translated paragraph when the same word is tapped again', () => {
    const paragraph = translatedParagraph();
    const textNode = paragraph.firstChild as Text;
    const collapse = vi.fn();
    installCaretRangeAt(textNode, 7);
    expect(service.handleTap(doc, 10, 20, 0, view, translate, collapse)).toBe(true);
    view.deleteAnnotation.mockClear();
    const span = paragraph.querySelector<HTMLElement>('[data-source-word-id="1"]')!;

    expect(service.handleTap(doc, 10, 20, 0, view, translate, collapse)).toBe(true);

    expect(collapse).toHaveBeenCalledWith(paragraph);
    expect(view.deleteAnnotation).toHaveBeenCalledWith({value: 'cfi-word'});
    expect(span.classList.contains(TRANSLATION_WORD_ACTIVE_CLASS)).toBe(false);
  });

  it('collapses the translated paragraph when the highlighted segment is tapped', () => {
    const paragraph = translatedParagraph();
    const textNode = paragraph.firstChild as Text;
    const collapse = vi.fn();
    installCaretRangeAt(textNode, 7);
    expect(service.handleTap(doc, 10, 20, 0, view, translate, collapse)).toBe(true);
    view.deleteAnnotation.mockClear();
    const span = paragraph.querySelector<HTMLElement>('[data-source-word-id="1"]')!;
    installCaretRangeAt(span.firstChild as Text, 2);

    expect(service.handleTap(doc, 500, 500, 0, view, translate, collapse)).toBe(true);

    expect(collapse).toHaveBeenCalledWith(paragraph);
    expect(span.classList.contains(TRANSLATION_WORD_ACTIVE_CLASS)).toBe(false);
  });

  it('collapses when the fallback-highlighted segment is tapped', () => {
    const paragraph = translatedParagraph({
      sourceWords: [
        {id: 0, start: 0, end: 5, text: 'Hello'},
        {id: 1, start: 6, end: 11, text: 'brave'},
        {id: 2, start: 12, end: 17, text: 'world'},
      ],
      segments: [
        {text: 'Привет храбрый мир', sourceId: 1},
      ],
    });
    const textNode = paragraph.firstChild as Text;
    const collapse = vi.fn();
    installCaretRangeAt(textNode, 13);
    expect(service.handleTap(doc, 10, 20, 0, view, translate, collapse)).toBe(true);
    const span = paragraph.querySelector<HTMLElement>('[data-source-word-id="1"]')!;
    installCaretRangeAt(span.firstChild as Text, 2);

    expect(service.handleTap(doc, 500, 500, 0, view, translate, collapse)).toBe(true);

    expect(collapse).toHaveBeenCalledWith(paragraph);
  });

  it('cancels a pending translation when the same word is tapped again', async () => {
    doc.body.innerHTML = '<p>Hello brave world</p>';
    const [extraction] = extractParagraphs(doc);
    const deferred = deferredTranslation();
    const collapse = vi.fn();
    translate.mockReturnValueOnce(deferred.promise);
    installCaretRangeAt(extraction.element.firstChild as Text, 7);

    expect(service.handleTap(doc, 10, 20, 0, view, translate, collapse)).toBe(true);
    expect(service.handleTap(doc, 10, 20, 0, view, translate, collapse)).toBe(true);

    expect(collapse).toHaveBeenCalledWith(extraction.element);

    deferred.resolve(dom.setTranslation(extraction, 'Привет храбрый мир', alignment));
    await deferred.promise;
    await Promise.resolve();

    expect(view.addAnnotation).not.toHaveBeenCalled();
  });

  it('consumes a tap on unaligned text inside the translation block', () => {
    const paragraph = translatedParagraph({
      sourceWords: [
        {id: 0, start: 0, end: 5, text: 'Hello'},
        {id: 1, start: 6, end: 11, text: 'brave'},
        {id: 2, start: 12, end: 17, text: 'world'},
      ],
      segments: [
        {text: 'Привет ', sourceId: 0},
        {text: 'храбрый ', sourceId: 1},
        {text: 'мир', sourceId: 2},
        {text: '!', sourceId: null},
      ],
    });
    installCaretRangeAt(paragraph.firstChild as Text, 7);
    expect(service.handleTap(doc, 10, 20, 0, view, translate)).toBe(true);
    view.deleteAnnotation.mockClear();
    const block = paragraph.querySelector<HTMLElement>('.grimmory-translation')!;
    const plain = Array.from(block.childNodes).find(node => node.nodeType === Node.TEXT_NODE) as Text;
    installCaretRangeAt(plain, 0);

    expect(service.handleTap(doc, 10, 20, 0, view, translate)).toBe(true);

    expect(view.deleteAnnotation).not.toHaveBeenCalled();
  });

  it('does not collapse a whole-block pair from a punctuation tap in the source', () => {
    doc.body.innerHTML = '<p>Hello, brave world</p>';
    const [extraction] = extractParagraphs(doc);
    dom.setTranslation(extraction, 'Привет, храбрый мир', {
      sourceWords: [
        {id: 0, start: 0, end: 5, text: 'Hello'},
        {id: 1, start: 7, end: 12, text: 'brave'},
        {id: 2, start: 13, end: 18, text: 'world'},
      ],
      segments: [
        {text: 'Привет, храбрый мир', sourceId: null},
      ],
    });
    const textNode = extraction.element.firstChild as Text;
    const collapse = vi.fn();
    installCaretRangeAt(textNode, 8);
    expect(service.handleTap(doc, 10, 20, 0, view, translate, collapse)).toBe(true);

    installCaretRangeAt(textNode, 6);

    expect(service.handleTap(doc, 10, 20, 0, view, translate, collapse)).toBe(false);
    expect(collapse).not.toHaveBeenCalled();
  });

  it('clears a pinned pair only when its document is no longer visible', () => {
    const paragraph = translatedParagraph();
    installCaretRangeAt(paragraph.firstChild as Text, 7);
    service.handleTap(doc, 10, 20, 0, view, translate);

    service.clearForDocuments([doc]);
    expect(view.deleteAnnotation).not.toHaveBeenCalled();

    service.clearForDocuments([document.implementation.createHTMLDocument('next')]);
    expect(view.deleteAnnotation).toHaveBeenCalledWith({value: 'cfi-word'});
  });

  it('returns false when the caret is unavailable or no view is supplied', () => {
    translatedParagraph();

    expect(service.handleTap(doc, 10, 20, 0, null as unknown as WordHighlightView, translate)).toBe(false);
    expect(service.handleTap(doc, 10, 20, 0, view, translate)).toBe(false);
    expect(view.addAnnotation).not.toHaveBeenCalled();
  });
});
