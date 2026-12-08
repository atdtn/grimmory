import {inject, Service} from '@angular/core';
import {AnnotationStyle, ReaderAnnotationService} from '../annotations/annotation-renderer.service';
import {TranslationAlignment} from './translation-api.service';
import {TranslatedParagraph, TRANSLATION_WORD_ACTIVE_CLASS, TranslationDomService} from './translation-dom.service';
import {
  extractParagraph,
  ParagraphExtraction,
  rangeForOffsets,
  TRANSLATION_HIDDEN_CLASS,
  TRANSLATION_PARAGRAPH_SELECTOR,
} from './paragraph-text.util';

export const TRANSLATION_WORD_HIGHLIGHT_COLOR = '#38bdf8';

export interface WordHighlightView {
  getCFI(index: number, range: Range): string | null;
  addAnnotation(annotation: { value: string }): void;
  deleteAnnotation(annotation: { value: string }): Promise<void> | void;
}

interface Point {
  node: Node;
  offset: number;
}

type SourceWord = TranslationAlignment['sourceWords'][number];

interface WordHit {
  paragraph: HTMLElement;
  translated: TranslatedParagraph;
  extraction: ParagraphExtraction;
  word: SourceWord;
}

interface ActiveHighlight {
  cfi: string | null;
  style: { color: string; style: AnnotationStyle } | null;
  spans: HTMLElement[];
  view: WordHighlightView;
}

interface ActiveKey {
  element: HTMLElement;
  ids: number[];
}

interface LegacyCaretDocument {
  caretRangeFromPoint?: (x: number, y: number) => Range | null;
}

function caretRangeAt(doc: Document, x: number, y: number): Range | null {
  // SAFETY: Chromium and WebKit expose caretRangeFromPoint although the DOM typings mark it
  // deprecated; the typeof guard verifies the method exists before this view calls it.
  const legacy = doc as Partial<LegacyCaretDocument>;
  return typeof legacy.caretRangeFromPoint === 'function' ? legacy.caretRangeFromPoint(x, y) : null;
}

@Service()
export class ReaderWordAlignmentService {
  private readonly dom = inject(TranslationDomService);
  private readonly annotations = inject(ReaderAnnotationService);
  private active: ActiveHighlight | null = null;
  private activeKey: ActiveKey | null = null;

  handleTap(doc: Document, x: number, y: number, index: number, view: WordHighlightView | null): boolean {
    this.clear();

    if (!view || doc.documentElement.classList.contains(TRANSLATION_HIDDEN_CLASS)) {
      return false;
    }

    const hit = this.resolvePoint(doc, x, y);
    if (!hit) {
      return false;
    }

    const range = rangeForOffsets(hit.extraction, hit.word.start, hit.word.end);
    this.applyHighlight(hit.translated, range, [hit.word], index, view);
    return true;
  }

  handleHover(doc: Document, x: number, y: number, index: number, view: WordHighlightView | null): void {
    if (!view || doc.documentElement.classList.contains(TRANSLATION_HIDDEN_CLASS)) {
      this.clear();
      return;
    }

    const hit = this.resolvePoint(doc, x, y);
    if (!hit) {
      this.clear();
      return;
    }

    const key = this.activeKey;
    if (key
      && key.element === hit.translated.element
      && key.ids.length === 1
      && key.ids[0] === hit.word.id) {
      return;
    }

    this.clear();
    const range = rangeForOffsets(hit.extraction, hit.word.start, hit.word.end);
    this.applyHighlight(hit.translated, range, [hit.word], index, view);
  }

  handleSelection(doc: Document, range: Range, index: number, view: WordHighlightView | null): boolean {
    this.clear();

    if (!view || doc.documentElement.classList.contains(TRANSLATION_HIDDEN_CLASS)) {
      return false;
    }

    const startElement = range.startContainer instanceof Element
      ? range.startContainer
      : range.startContainer.parentElement;
    const paragraph = startElement?.closest<HTMLElement>(TRANSLATION_PARAGRAPH_SELECTOR);
    if (!paragraph) {
      return false;
    }

    const translated = this.dom.getParagraph(paragraph);
    if (!translated?.alignment) {
      return false;
    }

    const extraction = extractParagraph(paragraph);
    if (!extraction) {
      return false;
    }

    const words = this.selectedWords(range, translated, extraction);
    if (words.length === 0) {
      return false;
    }

    this.applyHighlight(translated, null, words, index, view, false);
    return true;
  }

  clear(): void {
    const active = this.active;
    this.active = null;
    this.activeKey = null;
    if (!active) {
      return;
    }

    active.spans.forEach(span => span.classList.remove(TRANSLATION_WORD_ACTIVE_CLASS));
    if (active.cfi && active.style && this.annotations.getAnnotationStyle(active.cfi) === active.style) {
      this.annotations.removeTransientStyle(active.cfi);
      try {
        void Promise.resolve(active.view.deleteAnnotation({value: active.cfi})).catch(() => undefined);
      } catch {
        // The overlayer is best-effort; a failed removal must not break navigation.
      }
    }
  }

  private selectedWords(
    range: Range,
    translated: TranslatedParagraph,
    extraction: ParagraphExtraction
  ): SourceWord[] {
    const alignment = translated.alignment;
    if (!alignment) {
      return [];
    }

    if (translated.block.contains(range.startContainer)) {
      const ids = new Set<number>();
      translated.block.querySelectorAll<HTMLElement>('[data-source-word-id]').forEach(span => {
        if (range.intersectsNode(span)) {
          ids.add(Number(span.dataset['sourceWordId']));
        }
      });
      return alignment.sourceWords.filter(word => ids.has(word.id));
    }

    const offsets = this.selectionOffsets(extraction, range);
    if (!offsets) {
      return [];
    }
    return alignment.sourceWords.filter(word => word.start < offsets.end && word.end > offsets.start);
  }

  private selectionOffsets(extraction: ParagraphExtraction, range: Range): { start: number; end: number } | null {
    const start = this.boundaryOffset(extraction, range.startContainer, range.startOffset, false);
    const end = this.boundaryOffset(extraction, range.endContainer, range.endOffset, true);
    if (start == null || end == null || end <= start) {
      return null;
    }
    return {start, end};
  }

  private boundaryOffset(extraction: ParagraphExtraction, container: Node, offset: number, isEnd: boolean): number | null {
    if (container.nodeType === Node.TEXT_NODE) {
      const chunk = extraction.chunks.find(candidate => candidate.node === container);
      return chunk ? chunk.start + offset - chunk.nodeStart - extraction.leadingTrim : null;
    }
    if (!(container instanceof Element)) {
      return null;
    }

    const childIndex = isEnd ? offset - 1 : offset;
    const child = childIndex >= 0 && childIndex < container.childNodes.length
      ? container.childNodes[childIndex]
      : null;
    const textNode = child ? this.textNodeAt(child, isEnd) : null;
    if (textNode) {
      const chunk = extraction.chunks.find(candidate => candidate.node === textNode);
      if (chunk) {
        return (isEnd ? chunk.end : chunk.start) - extraction.leadingTrim;
      }
    }
    return isEnd ? extraction.text.length : 0;
  }

  private textNodeAt(node: Node, isEnd: boolean): Text | null {
    if (node instanceof Text) {
      return node;
    }
    const doc = node.ownerDocument;
    if (!doc) {
      return null;
    }
    const walker = doc.createTreeWalker(node, NodeFilter.SHOW_TEXT);
    let found: Text | null = null;
    let current: Node | null;
    while ((current = walker.nextNode())) {
      if (!(current instanceof Text)) {
        continue;
      }
      found = current;
      if (!isEnd) {
        break;
      }
    }
    return found;
  }

  private applyHighlight(
    translated: TranslatedParagraph,
    range: Range | null,
    words: SourceWord[],
    index: number,
    view: WordHighlightView,
    drawSource = true
  ): void {
    const cfi = drawSource && range ? view.getCFI(index, range) : null;
    const ids = new Set(words.map(word => word.id));
    const spans = Array.from(translated.block.querySelectorAll<HTMLElement>('[data-source-word-id]'))
      .filter(span => ids.has(Number(span.dataset['sourceWordId'])));
    spans.forEach(span => span.classList.add(TRANSLATION_WORD_ACTIVE_CLASS));

    const savedAnnotation = cfi ? this.annotations.getAnnotationStyle(cfi) : undefined;
    let transientStyle: { color: string; style: AnnotationStyle } | null = null;
    if (cfi && !savedAnnotation) {
      transientStyle = {color: TRANSLATION_WORD_HIGHLIGHT_COLOR, style: 'highlight'};
      this.annotations.setTransientStyle(cfi, transientStyle);
      view.addAnnotation({value: cfi});
    }

    this.active = {cfi: transientStyle ? cfi : null, style: transientStyle, spans, view};
    this.activeKey = {element: translated.element, ids: [...ids]};
  }

  private resolvePoint(doc: Document, x: number, y: number): WordHit | null {
    const point = this.pointFromCaret(doc, x, y);
    if (!point) {
      return null;
    }

    const element = point.node instanceof Element ? point.node : point.node.parentElement;
    const paragraph = element?.closest<HTMLElement>(TRANSLATION_PARAGRAPH_SELECTOR);
    if (!paragraph) {
      return null;
    }

    const translated = this.dom.getParagraph(paragraph);
    if (!translated?.alignment) {
      return null;
    }

    const hit = this.wordAtPoint(point, paragraph, translated);
    return hit ? {paragraph, translated, extraction: hit.extraction, word: hit.word} : null;
  }

  private pointFromCaret(doc: Document, x: number, y: number): Point | null {
    const range = caretRangeAt(doc, x, y);
    if (range) {
      return {node: range.startContainer, offset: range.startOffset};
    }

    if (typeof doc.caretPositionFromPoint === 'function') {
      const position = doc.caretPositionFromPoint(x, y);
      if (position) {
        return {node: position.offsetNode, offset: position.offset};
      }
    }

    return null;
  }

  private wordAtPoint(point: Point, paragraph: HTMLElement, translated: TranslatedParagraph): { word: SourceWord; extraction: ParagraphExtraction } | null {
    const alignment = translated.alignment;
    if (!alignment) {
      return null;
    }

    const element = point.node instanceof Element ? point.node : point.node.parentElement;
    const segment = element?.closest<HTMLElement>('[data-source-word-id]');
    if (segment && translated.block.contains(segment)) {
      const id = Number(segment.dataset['sourceWordId']);
      const word = alignment.sourceWords.find(candidate => candidate.id === id);
      const extraction = extractParagraph(paragraph);
      return word && extraction ? {word, extraction} : null;
    }

    if (point.node.nodeType !== Node.TEXT_NODE || translated.block.contains(point.node)) {
      return null;
    }

    const extraction = extractParagraph(paragraph);
    if (!extraction) {
      return null;
    }
    const chunk = extraction.chunks.find(candidate => candidate.node === point.node);
    if (!chunk) {
      return null;
    }

    const offset = chunk.start + point.offset - chunk.nodeStart - extraction.leadingTrim;
    const words = alignment.sourceWords;
    const word = words.find(candidate => offset >= candidate.start && offset < candidate.end)
      ?? words.find(candidate => offset === candidate.end);

    return word ? {word, extraction} : null;
  }
}
