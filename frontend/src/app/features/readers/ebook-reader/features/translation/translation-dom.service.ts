import {Service} from '@angular/core';
import {
  ParagraphExtraction,
  TRANSLATION_BLOCK_CLASS,
  TRANSLATION_HIDDEN_CLASS,
} from './paragraph-text.util';
import {TranslationAlignment} from './translation-api.service';

export interface TranslatedParagraph {
  element: HTMLElement;
  sourceText: string;
  block: HTMLElement;
  alignment: TranslationAlignment | null;
}

export const TRANSLATION_WORD_ACTIVE_CLASS = 'grimmory-translation-word-active';
export const TRANSLATION_WORD_HIGHLIGHT_COLOR = '#38bdf8';

@Service()
export class TranslationDomService {
  private readonly registry = new WeakMap<HTMLElement, TranslatedParagraph>();

  setTranslation(
    extraction: ParagraphExtraction,
    translatedText: string,
    alignment: TranslationAlignment | null = null
  ): TranslatedParagraph {
    this.ensureStyles(extraction.element.ownerDocument);

    let block = extraction.element.lastElementChild;
    if (!block?.classList.contains(TRANSLATION_BLOCK_CLASS)) {
      block = extraction.element.ownerDocument.createElement('span');
      block.className = TRANSLATION_BLOCK_CLASS;
      block.setAttribute('lang', 'ru');
      extraction.element.appendChild(block);
    }

    block.textContent = '';
    if (alignment && alignment.segments.length > 0) {
      for (const segment of alignment.segments) {
        if (segment.sourceId == null) {
          block.appendChild(extraction.element.ownerDocument.createTextNode(segment.text));
        } else {
          const span = extraction.element.ownerDocument.createElement('span');
          span.className = 'grimmory-translation-segment';
          span.dataset['sourceWordId'] = String(segment.sourceId);
          span.textContent = segment.text;
          block.appendChild(span);
        }
      }
    } else {
      block.textContent = translatedText;
    }

    const translated: TranslatedParagraph = {
      element: extraction.element,
      sourceText: extraction.text,
      block: block as HTMLElement,
      alignment,
    };
    this.registry.set(extraction.element, translated);
    return translated;
  }

  getParagraph(element: HTMLElement): TranslatedParagraph | null {
    return this.registry.get(element) ?? null;
  }

  removeTranslation(element: HTMLElement): void {
    const translated = this.registry.get(element);
    if (!translated) {
      return;
    }
    translated.block.remove();
    this.registry.delete(element);
  }

  setVisible(doc: Document, visible: boolean): void {
    this.ensureStyles(doc);
    doc.documentElement.classList.toggle(TRANSLATION_HIDDEN_CLASS, !visible);
  }

  private ensureStyles(doc: Document): void {
    const styleId = 'grimmory-translation-styles';
    if (doc.getElementById(styleId)) {
      return;
    }

    const style = doc.createElement('style');
    style.id = styleId;
    style.textContent = `
      .${TRANSLATION_BLOCK_CLASS} {
        display: block;
        margin-top: 0.35em;
        padding-left: 0.6em;
        border-left: 2px solid color-mix(in srgb, currentColor 25%, transparent);
        font-style: normal;
        opacity: 0.72;
        white-space: pre-wrap;
        -webkit-user-select: none !important;
        user-select: none !important;
      }

      .${TRANSLATION_HIDDEN_CLASS} .${TRANSLATION_BLOCK_CLASS} {
        display: none !important;
      }

      .${TRANSLATION_WORD_ACTIVE_CLASS} {
        background-color: color-mix(in srgb, ${TRANSLATION_WORD_HIGHLIGHT_COLOR} 55%, transparent) !important;
        border-radius: 2px;
      }

      .${TRANSLATION_BLOCK_CLASS}:has(.${TRANSLATION_WORD_ACTIVE_CLASS}),
      .${TRANSLATION_BLOCK_CLASS}.${TRANSLATION_WORD_ACTIVE_CLASS} {
        opacity: 1 !important;
      }
    `;
    doc.head.appendChild(style);
  }
}
