import {Service} from '@angular/core';
import {
  ParagraphExtraction,
  TRANSLATION_BLOCK_CLASS,
  TRANSLATION_HIDDEN_CLASS,
} from './paragraph-text.util';

export interface TranslatedParagraph {
  element: HTMLElement;
  sourceText: string;
  block: HTMLElement;
}

@Service()
export class TranslationDomService {
  private readonly registry = new WeakMap<HTMLElement, TranslatedParagraph>();

  setTranslation(extraction: ParagraphExtraction, translatedText: string): TranslatedParagraph {
    this.ensureStyles(extraction.element.ownerDocument);

    let block = extraction.element.lastElementChild;
    if (!block?.classList.contains(TRANSLATION_BLOCK_CLASS)) {
      block = extraction.element.ownerDocument.createElement('span');
      block.className = TRANSLATION_BLOCK_CLASS;
      block.setAttribute('lang', 'ru');
      extraction.element.appendChild(block);
    }

    block.textContent = translatedText;

    const translated: TranslatedParagraph = {
      element: extraction.element,
      sourceText: extraction.text,
      block: block as HTMLElement,
    };
    this.registry.set(extraction.element, translated);
    return translated;
  }

  getParagraph(element: HTMLElement): TranslatedParagraph | null {
    return this.registry.get(element) ?? null;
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
      }

      .${TRANSLATION_HIDDEN_CLASS} .${TRANSLATION_BLOCK_CLASS} {
        display: none !important;
      }
    `;
    doc.head.appendChild(style);
  }
}
