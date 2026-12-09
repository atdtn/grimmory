import {inject, Service} from '@angular/core';
import {AnnotationStyle, ReaderAnnotationService} from '../annotations/annotation-renderer.service';
import {TranslationAlignment} from './translation-api.service';
import {TranslatedParagraph, TRANSLATION_WORD_ACTIVE_CLASS, TRANSLATION_WORD_HIGHLIGHT_COLOR, TranslationDomService} from './translation-dom.service';
import {
  extractParagraph,
  ParagraphExtraction,
  rangeForOffsets,
  TRANSLATION_HIDDEN_CLASS,
  TRANSLATION_PARAGRAPH_SELECTOR,
} from './paragraph-text.util';

export {TRANSLATION_WORD_HIGHLIGHT_COLOR};

export type ParagraphTranslator = (extraction: ParagraphExtraction) => Promise<TranslatedParagraph | null>;

export interface WordHighlightView {
  getCFI(index: number, range: Range): string | null;
  addAnnotation(annotation: { value: string }): void;
  deleteAnnotation(annotation: { value: string }): Promise<void> | void;
}

interface Point {
  node: Node;
  offset: number;
}

type HighlightKind = 'tap' | 'hover' | 'selection';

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
  spanIds: number[];
  wholeBlock: boolean;
  view: WordHighlightView;
  kind: HighlightKind;
  doc: Document;
}

interface ActiveKey {
  element: HTMLElement;
  ids: number[];
}

interface SourceTapCandidate {
  extraction: ParagraphExtraction;
  offset: number;
  x: number;
  y: number;
}

interface LegacyCaretDocument {
  caretRangeFromPoint?: (x: number, y: number) => Range | null;
}

const WORD_CODE_POINT = /[\p{L}\p{N}\p{M}]/u;

function caretRangeAt(doc: Document, x: number, y: number): Range | null {
  // SAFETY: Chromium and WebKit expose caretRangeFromPoint although the DOM typings mark it
  // deprecated; the typeof guard verifies the method exists before this view calls it.
  const legacy = doc as Partial<LegacyCaretDocument>;
  return typeof legacy.caretRangeFromPoint === 'function' ? legacy.caretRangeFromPoint(x, y) : null;
}

function isWordCodePoint(codePoint: number | undefined): boolean {
  return codePoint !== undefined && WORD_CODE_POINT.test(String.fromCodePoint(codePoint));
}

function isSourceWordOffset(text: string, offset: number): boolean {
  if (offset < 0 || offset > text.length) {
    return false;
  }
  if (offset < text.length && isWordCodePoint(text.codePointAt(offset))) {
    return true;
  }
  return offset === text.length && offset > 0 && isWordCodePoint(text.codePointAt(offset - 1));
}

@Service()
export class ReaderWordAlignmentService {
  private readonly dom = inject(TranslationDomService);
  private readonly annotations = inject(ReaderAnnotationService);
  private active: ActiveHighlight | null = null;
  private activeKey: ActiveKey | null = null;
  private tapGeneration = 0;
  private pendingTap = false;
  private pendingTarget: {element: HTMLElement; offset: number} | null = null;

  handleTap(
    doc: Document,
    x: number,
    y: number,
    index: number,
    view: WordHighlightView | null,
    translate: ParagraphTranslator,
    collapse: (element: HTMLElement) => void = () => undefined,
    cancelPending: () => void = () => undefined,
    canStartTranslation = true
  ): boolean {
    if (!view || doc.documentElement.classList.contains(TRANSLATION_HIDDEN_CLASS)) {
      this.clear();
      return false;
    }

    const point = this.pointFromCaret(doc, x, y);
    if (!point) {
      return false;
    }

    const element = point.node instanceof Element ? point.node : point.node.parentElement;
    const paragraph = element?.closest<HTMLElement>(TRANSLATION_PARAGRAPH_SELECTOR);
    if (!paragraph) {
      return false;
    }

    const translated = this.dom.getParagraph(paragraph);
    if (translated?.alignment) {
      const pointInTranslation = translated.block.contains(point.node);
      const hit = this.wordAtPoint(point, paragraph, translated);
      if (!hit) {
        if (pointInTranslation && this.isTappedWord(paragraph, -1, true)) {
          this.clear();
          collapse(paragraph);
          return true;
        }
        return pointInTranslation;
      }
      const range = rangeForOffsets(hit.extraction, hit.word.start, hit.word.end);
      if (!range || (!pointInTranslation && !this.pointTouchesRange(range, x, y))) {
        return false;
      }
      if (this.isTappedWord(paragraph, hit.word.id, pointInTranslation)) {
        cancelPending();
        this.clear();
        collapse(paragraph);
        return true;
      }
      cancelPending();
      this.clear();
      this.applyHighlight(translated, range, [hit.word], index, view, true, 'tap');
      return true;
    }

    // A tap in a page-turn zone belongs to navigation unless it targets a translated paragraph.
    if (!canStartTranslation) {
      return false;
    }

    const candidate = this.sourceCandidate(point, paragraph, translated, x, y);
    if (!candidate) {
      return false;
    }
    if (this.pendingTarget
      && this.pendingTarget.element === candidate.extraction.element
      && this.pendingTarget.offset === candidate.offset) {
      this.clear();
      collapse(candidate.extraction.element);
      return true;
    }
    this.clear();
    this.requestHighlight(candidate, index, view, translate);
    return true;
  }

  handleHover(doc: Document, x: number, y: number, index: number, view: WordHighlightView | null): void {
    if (this.pendingTap || this.active?.kind === 'tap') {
      return;
    }

    if (!view || doc.documentElement.classList.contains(TRANSLATION_HIDDEN_CLASS)) {
      this.clearActive();
      return;
    }

    const hit = this.resolvePoint(doc, x, y);
    if (!hit) {
      this.clearActive();
      return;
    }

    const key = this.activeKey;
    if (key
      && key.element === hit.translated.element
      && key.ids.length === 1
      && key.ids[0] === hit.word.id) {
      return;
    }

    this.clearActive();
    const range = rangeForOffsets(hit.extraction, hit.word.start, hit.word.end);
    this.applyHighlight(hit.translated, range, [hit.word], index, view, true, 'hover');
  }

  handleSelection(doc: Document, range: Range, index: number, view: WordHighlightView | null): boolean {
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

    this.clear();
    this.applyHighlight(translated, null, words, index, view, false, 'selection');
    return true;
  }

  clear(): void {
    this.cancelPendingTap();
    this.clearActive();
  }

  clearPreview(): void {
    if (this.active && this.active.kind !== 'tap') {
      this.clearActive();
    }
  }

  clearForDocuments(docs: Document[]): void {
    if (this.active && !docs.includes(this.active.doc)) {
      this.clearActive();
    }
    if (this.pendingTarget && !docs.includes(this.pendingTarget.element.ownerDocument)) {
      this.cancelPendingTap();
    }
  }

  private isTappedWord(paragraph: HTMLElement, wordId: number, inTranslation: boolean): boolean {
    if (this.active?.kind !== 'tap' || this.activeKey?.element !== paragraph) {
      return false;
    }
    if (inTranslation) {
      return this.active.wholeBlock || this.active.spanIds.includes(wordId);
    }
    return this.activeKey.ids.length === 1 && this.activeKey.ids[0] === wordId;
  }

  private requestHighlight(
    candidate: SourceTapCandidate,
    index: number,
    view: WordHighlightView,
    translate: ParagraphTranslator
  ): void {
    const generation = ++this.tapGeneration;
    this.pendingTap = true;
    this.pendingTarget = {element: candidate.extraction.element, offset: candidate.offset};
    void translate(candidate.extraction)
      .then(translated => this.applyPendingHighlight(translated, candidate, index, view, generation))
      .catch(() => {
        if (generation === this.tapGeneration) {
          this.pendingTap = false;
          this.pendingTarget = null;
        }
      });
  }

  private applyPendingHighlight(
    translated: TranslatedParagraph | null,
    candidate: SourceTapCandidate,
    index: number,
    view: WordHighlightView,
    generation: number
  ): void {
    if (generation !== this.tapGeneration) {
      return;
    }
    this.pendingTap = false;
    this.pendingTarget = null;
    if (!this.canHighlight(translated)) {
      return;
    }

    const words = translated.alignment.sourceWords;
    const word = words.find(candidateWord => candidate.offset >= candidateWord.start && candidate.offset < candidateWord.end)
      ?? words.find(candidateWord => candidate.offset === candidateWord.end);
    if (!word) {
      return;
    }

    const range = rangeForOffsets(candidate.extraction, word.start, word.end);
    if (!range) {
      return;
    }

    this.applyHighlight(translated, range, [word], index, view, true, 'tap');
  }

  private canHighlight(
    translated: TranslatedParagraph | null
  ): translated is TranslatedParagraph & { alignment: TranslationAlignment } {
    if (!translated?.alignment) {
      return false;
    }
    const doc = translated.element.ownerDocument;
    if (!doc.isConnected || doc.documentElement.classList.contains(TRANSLATION_HIDDEN_CLASS)) {
      return false;
    }
    return this.dom.getParagraph(translated.element) === translated;
  }

  private sourceCandidate(
    point: Point,
    paragraph: HTMLElement,
    translated: TranslatedParagraph | null,
    x: number,
    y: number
  ): SourceTapCandidate | null {
    if (point.node.nodeType !== Node.TEXT_NODE) {
      return null;
    }
    if (translated?.block.contains(point.node)) {
      return null;
    }
    if (paragraph.querySelector(TRANSLATION_PARAGRAPH_SELECTOR)) {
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
    if (!isSourceWordOffset(extraction.text, offset)) {
      return null;
    }
    return {extraction, offset, x, y};
  }

  private pointTouchesRange(range: Range, x: number, y: number): boolean {
    if (typeof range.getClientRects !== 'function') {
      return true;
    }
    const rects = Array.from(range.getClientRects());
    // Detached or unrendered paragraphs have no boxes; the word match above is the best
    // available signal there, so the tap is still accepted.
    if (rects.length === 0) {
      return true;
    }
    return rects.some(rect => x >= rect.left && x <= rect.right && y >= rect.top && y <= rect.bottom);
  }

  private cancelPendingTap(): void {
    this.tapGeneration++;
    this.pendingTap = false;
    this.pendingTarget = null;
  }

  private clearActive(): void {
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
    drawSource = true,
    kind: HighlightKind = 'hover'
  ): void {
    const cfi = drawSource && range ? view.getCFI(index, range) : null;
    const ids = new Set(words.map(word => word.id));
    const spans = this.translationSpans(translated, words);
    spans.forEach(span => span.classList.add(TRANSLATION_WORD_ACTIVE_CLASS));

    const savedAnnotation = cfi ? this.annotations.getAnnotationStyle(cfi) : undefined;
    let transientStyle: { color: string; style: AnnotationStyle } | null = null;
    if (cfi && !savedAnnotation) {
      transientStyle = {color: TRANSLATION_WORD_HIGHLIGHT_COLOR, style: 'highlight'};
      this.annotations.setTransientStyle(cfi, transientStyle);
      view.addAnnotation({value: cfi});
    }

    const spanIds = spans
      .map(span => Number(span.dataset['sourceWordId']))
      .filter(id => Number.isFinite(id));
    const wholeBlock = spans.length === 1 && spans[0] === translated.block;

    this.active = {
      cfi: transientStyle ? cfi : null,
      style: transientStyle,
      spans,
      spanIds,
      wholeBlock,
      view,
      kind,
      doc: translated.element.ownerDocument,
    };
    this.activeKey = {element: translated.element, ids: [...ids]};
  }

  private translationSpans(translated: TranslatedParagraph, words: SourceWord[]): HTMLElement[] {
    const mapped = Array.from(translated.block.querySelectorAll<HTMLElement>('[data-source-word-id]'));
    const ids = new Set(words.map(word => word.id));
    const exact = mapped.filter(span => ids.has(Number(span.dataset['sourceWordId'])));
    if (exact.length > 0) {
      return exact;
    }
    if (words.length !== 1) {
      return [];
    }
    if (mapped.length === 0) {
      return [translated.block];
    }

    const target = words[0].id;
    let nearest = mapped[0];
    let distance = Math.abs(Number(nearest.dataset['sourceWordId']) - target);
    for (const span of mapped.slice(1)) {
      const candidateDistance = Math.abs(Number(span.dataset['sourceWordId']) - target);
      if (candidateDistance < distance) {
        nearest = span;
        distance = candidateDistance;
      }
    }
    return [nearest];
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
