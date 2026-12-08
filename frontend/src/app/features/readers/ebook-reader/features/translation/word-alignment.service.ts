import {inject, Service} from '@angular/core';
import {ReaderAnnotationService} from '../annotations/annotation-renderer.service';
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
  word: SourceWord;
  extraction: ParagraphExtraction;
}

interface ActiveHighlight {
  cfi: string | null;
  spans: HTMLElement[];
  view: WordHighlightView;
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

  handleTap(doc: Document, x: number, y: number, index: number, view: WordHighlightView | null): boolean {
    this.clear();

    if (!view || doc.documentElement.classList.contains(TRANSLATION_HIDDEN_CLASS)) {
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
    if (!translated?.alignment) {
      return false;
    }

    const hit = this.wordAtPoint(point, paragraph, translated);
    if (!hit) {
      return false;
    }

    const range = rangeForOffsets(hit.extraction, hit.word.start, hit.word.end);
    const cfi = range ? view.getCFI(index, range) : null;
    const spans = Array.from(translated.block.querySelectorAll<HTMLElement>('[data-source-word-id]'))
      .filter(span => span.dataset['sourceWordId'] === String(hit.word.id));
    spans.forEach(span => span.classList.add(TRANSLATION_WORD_ACTIVE_CLASS));

    const savedAnnotation = cfi ? this.annotations.getAnnotationStyle(cfi) : undefined;
    if (cfi && !savedAnnotation) {
      this.annotations.setTransientStyle(cfi, {color: TRANSLATION_WORD_HIGHLIGHT_COLOR, style: 'highlight'});
      view.addAnnotation({value: cfi});
    }

    this.active = {cfi: savedAnnotation ? null : cfi, spans, view};
    return true;
  }

  clear(): void {
    const active = this.active;
    if (!active) {
      return;
    }
    this.active = null;

    active.spans.forEach(span => span.classList.remove(TRANSLATION_WORD_ACTIVE_CLASS));
    if (active.cfi) {
      this.annotations.removeTransientStyle(active.cfi);
      try {
        void Promise.resolve(active.view.deleteAnnotation({value: active.cfi})).catch(() => undefined);
      } catch {
        // The overlayer is best-effort; a failed removal must not break navigation.
      }
    }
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

  private wordAtPoint(point: Point, paragraph: HTMLElement, translated: TranslatedParagraph): WordHit | null {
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
