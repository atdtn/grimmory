import {TestBed} from '@angular/core/testing';
import {beforeEach, describe, expect, it, vi} from 'vitest';
import type {Mock} from 'vitest';

import {ReaderAnnotationService} from '../annotations/annotation-renderer.service';
import {TranslationAlignment} from './translation-api.service';
import {TranslationDomService, TRANSLATION_WORD_ACTIVE_CLASS} from './translation-dom.service';
import {extractParagraphs} from './paragraph-text.util';
import {ReaderWordAlignmentService, TRANSLATION_WORD_HIGHLIGHT_COLOR, WordHighlightView} from './word-alignment.service';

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

  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [ReaderWordAlignmentService, TranslationDomService, ReaderAnnotationService],
    });
    service = TestBed.inject(ReaderWordAlignmentService);
    dom = TestBed.inject(TranslationDomService);
    annotations = TestBed.inject(ReaderAnnotationService);
    doc = document.implementation.createHTMLDocument('book');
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

    expect(service.handleTap(doc, 10, 20, 3, view)).toBe(true);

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

    expect(service.handleTap(doc, 10, 20, 0, view)).toBe(true);

    const [, range] = view.getCFI.mock.calls[0] as [number, Range];
    expect(range.toString()).toBe('world');
    expect(span.classList.contains(TRANSLATION_WORD_ACTIVE_CLASS)).toBe(true);
  });

  it('clears the previous pair when the next tap misses every word', () => {
    const paragraph = translatedParagraph();
    installCaretRangeAt(paragraph.firstChild as Text, 7);
    service.handleTap(doc, 10, 20, 0, view);
    const span = paragraph.querySelector<HTMLElement>('[data-source-word-id="1"]')!;

    doc.body.insertAdjacentHTML('beforeend', '<p>Plain paragraph</p>');
    installCaretRangeAt(doc.querySelectorAll('p')[1].firstChild as Text, 2);

    expect(service.handleTap(doc, 10, 20, 0, view)).toBe(false);

    expect(view.deleteAnnotation).toHaveBeenCalledWith({value: 'cfi-word'});
    expect(annotations.getAnnotationStyle('cfi-word')).toBeUndefined();
    expect(span.classList.contains(TRANSLATION_WORD_ACTIVE_CLASS)).toBe(false);
  });

  it('ignores taps while translations are hidden and clears the previous pair', () => {
    const paragraph = translatedParagraph();
    installCaretRangeAt(paragraph.firstChild as Text, 7);
    service.handleTap(doc, 10, 20, 0, view);
    view.addAnnotation.mockClear();

    dom.setVisible(doc, false);

    expect(service.handleTap(doc, 10, 20, 0, view)).toBe(false);
    expect(view.addAnnotation).not.toHaveBeenCalled();
    expect(view.deleteAnnotation).toHaveBeenCalledWith({value: 'cfi-word'});
  });

  it('treats a translated paragraph without alignment as a miss', () => {
    const paragraph = translatedParagraph(null);
    installCaretRangeAt(paragraph.firstChild as Text, 2);

    expect(service.handleTap(doc, 10, 20, 0, view)).toBe(false);
    expect(view.addAnnotation).not.toHaveBeenCalled();
  });

  it('falls back to caretPositionFromPoint when caretRangeFromPoint is unavailable', () => {
    const paragraph = translatedParagraph();
    const textNode = paragraph.firstChild as Text;
    Object.defineProperty(doc, 'caretPositionFromPoint', {
      value: () => ({offsetNode: textNode, offset: 7}),
      configurable: true,
    });

    expect(service.handleTap(doc, 10, 20, 0, view)).toBe(true);
    const [, range] = view.getCFI.mock.calls[0] as [number, Range];
    expect(range.toString()).toBe('brave');
  });

  it('leaves a saved annotation that shares the word CFI untouched', () => {
    const paragraph = translatedParagraph();
    const savedView = {addAnnotation: vi.fn(), deleteAnnotation: vi.fn(), showAnnotation: vi.fn()};
    annotations.addAnnotation(savedView, {value: 'cfi-word', color: '#f97316', style: 'underline'});

    installCaretRangeAt(paragraph.firstChild as Text, 7);
    expect(service.handleTap(doc, 10, 20, 0, view)).toBe(true);

    expect(view.addAnnotation).not.toHaveBeenCalled();
    expect(annotations.getAnnotationStyle('cfi-word')).toEqual({color: '#f97316', style: 'underline'});
    const span = paragraph.querySelector<HTMLElement>('[data-source-word-id="1"]')!;
    expect(span.classList.contains(TRANSLATION_WORD_ACTIVE_CLASS)).toBe(true);

    doc.body.insertAdjacentHTML('beforeend', '<p>Plain paragraph</p>');
    installCaretRangeAt(doc.querySelectorAll('p')[1].firstChild as Text, 2);
    expect(service.handleTap(doc, 10, 20, 0, view)).toBe(false);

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

  it('clears the pair when a selection misses translated paragraphs', () => {
    const paragraph = translatedParagraph();
    installCaretRangeAt(paragraph.firstChild as Text, 7);
    service.handleTap(doc, 10, 20, 0, view);

    doc.body.insertAdjacentHTML('beforeend', '<p>Plain paragraph</p>');
    const plainText = doc.querySelectorAll('p')[1].firstChild as Text;
    const range = doc.createRange();
    range.setStart(plainText, 0);
    range.setEnd(plainText, 4);

    expect(service.handleSelection(doc, range, 0, view)).toBe(false);
    expect(view.deleteAnnotation).toHaveBeenCalledWith({value: 'cfi-word'});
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

  it('returns false when the caret is unavailable or no view is supplied', () => {
    translatedParagraph();

    expect(service.handleTap(doc, 10, 20, 0, null as unknown as WordHighlightView)).toBe(false);
    expect(service.handleTap(doc, 10, 20, 0, view)).toBe(false);
    expect(view.addAnnotation).not.toHaveBeenCalled();
  });
});
