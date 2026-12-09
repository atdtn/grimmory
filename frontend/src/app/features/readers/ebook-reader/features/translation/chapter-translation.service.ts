import {inject, Service, signal} from '@angular/core';
import {Subscription} from 'rxjs';
import {MessageService} from '@openng/optimus-ui/api';
import {TranslocoService} from '@jsverse/transloco';
import {TranslationApiService} from './translation-api.service';
import {TranslatedParagraph, TranslationDomService} from './translation-dom.service';
import {ParagraphExtraction, paragraphContext} from './paragraph-text.util';
import {isLikelyTargetLanguage} from './language.util';
import {ReaderStateService} from '../../state/reader-state.service';

export type ChapterTranslationStatus = 'idle' | 'loading' | 'done' | 'error';

interface PendingTranslation {
  element: HTMLElement;
  sourceText: string;
  generation: number;
  subscription: Subscription | null;
  promise: Promise<TranslatedParagraph | null>;
  resolve: (translated: TranslatedParagraph | null) => void;
  settled: boolean;
}

@Service()
export class ChapterTranslationService {
  private readonly api = inject(TranslationApiService);
  private readonly dom = inject(TranslationDomService);
  private readonly stateService = inject(ReaderStateService);
  private readonly messageService = inject(MessageService);
  private readonly t = inject(TranslocoService);

  readonly status = signal<ChapterTranslationStatus>('idle');

  private bookId = 0;
  private bookFileId = 0;
  private generation = 0;
  private active: TranslatedParagraph | null = null;
  private pending: PendingTranslation | null = null;
  private available: () => boolean = () => true;

  initialize(bookId: number, bookFileId: number, available: () => boolean = () => true): void {
    this.bookId = bookId;
    this.bookFileId = bookFileId;
    this.available = available;
  }

  onSectionLoad(doc: Document | null | undefined): void {
    if (this.pending && !this.pending.element.ownerDocument.isConnected) {
      this.settleStale(this.pending);
    }
    if (!doc) {
      return;
    }
    const visible = this.stateService.state().translationEnabled && this.available();
    this.dom.setVisible(doc, visible);
    if (!this.active && !this.pending) {
      this.status.set('idle');
    }
  }

  setEnabled(doc: Document | null, enabled: boolean): void {
    if (!enabled || !this.available()) {
      this.cancelPending();
      this.removeActive();
      if (doc) {
        this.dom.setVisible(doc, false);
      }
      this.status.set('idle');
      return;
    }
    if (doc) {
      this.dom.setVisible(doc, true);
    }
  }

  translateParagraph(extraction: ParagraphExtraction): Promise<TranslatedParagraph | null> {
    const element = extraction.element;
    const doc = element.ownerDocument;

    if (this.active?.element === element && this.active.sourceText === extraction.text) {
      return Promise.resolve(this.active);
    }
    if (this.pending?.element === element && this.pending.sourceText === extraction.text) {
      return this.pending.promise;
    }

    this.cancelPending();
    this.removeActive();

    const state = this.stateService.state();
    if (!state.translationEnabled || !this.available() || !doc.isConnected
      || !/\p{L}/u.test(extraction.text) || isLikelyTargetLanguage(extraction.text)) {
      this.status.set('idle');
      return Promise.resolve(null);
    }

    const generation = ++this.generation;
    this.dom.setVisible(doc, true);
    this.status.set('loading');

    let settle!: (translated: TranslatedParagraph | null) => void;
    const promise = new Promise<TranslatedParagraph | null>(resolve => {
      settle = resolve;
    });
    const pending: PendingTranslation = {
      element,
      sourceText: extraction.text,
      generation,
      subscription: null,
      promise,
      resolve: translated => {
        if (pending.settled) {
          return;
        }
        pending.settled = true;
        settle(translated);
      },
      settled: false,
    };
    this.pending = pending;

    pending.subscription = this.api.translate(this.bookId, this.bookFileId, [extraction.text], {
      align: true,
      context: paragraphContext(element),
    }).subscribe({
      next: response => {
        if (!this.isCurrent(pending)) {
          this.settleStale(pending);
          return;
        }
        const item = response.items.at(0);
        if (!item?.text) {
          this.fail(pending, null);
          return;
        }
        const translated = this.dom.setTranslation(extraction, item.text, item.alignment ?? null);
        this.active = translated;
        this.pending = null;
        this.status.set('done');
        pending.resolve(translated);
      },
      error: (error: unknown) => {
        if (!this.isCurrent(pending)) {
          this.settleStale(pending);
          return;
        }
        this.fail(pending, error);
      },
    });

    return promise;
  }

  reset(): void {
    this.cancelPending();
    this.removeActive();
    this.status.set('idle');
  }

  private isCurrent(pending: PendingTranslation): boolean {
    return this.pending === pending
      && pending.generation === this.generation
      && pending.element.ownerDocument.isConnected;
  }

  private fail(pending: PendingTranslation, error: unknown): void {
    if (this.pending === pending) {
      this.pending = null;
      this.status.set('error');
      this.showError(error);
    }
    pending.resolve(null);
  }

  private settleStale(pending: PendingTranslation): void {
    if (this.pending === pending) {
      this.pending = null;
      this.status.set('idle');
    }
    pending.subscription?.unsubscribe();
    pending.resolve(null);
  }

  cancelPending(): void {
    const pending = this.pending;
    if (!pending) {
      return;
    }
    this.pending = null;
    this.generation++;
    pending.subscription?.unsubscribe();
    pending.resolve(null);
    this.status.set('idle');
  }

  collapse(element: HTMLElement): void {
    if (this.pending?.element === element) {
      this.cancelPending();
    }
    if (this.active?.element === element) {
      this.removeActive();
      this.status.set('idle');
    }
  }

  private removeActive(): void {
    const active = this.active;
    if (!active) {
      return;
    }
    this.active = null;
    this.dom.removeTranslation(active.element);
  }

  private showError(error: unknown): void {
    this.messageService.add({
      severity: 'error',
      summary: this.t.translate('readerEbook.translation.chapterErrorSummary'),
      detail: this.errorDetail(error),
    });
  }

  private errorDetail(error: unknown): string {
    if (typeof error === 'object' && error !== null && 'error' in error) {
      const body = error.error;
      if (typeof body === 'string' && body.trim()) {
        return body;
      }
      if (typeof body === 'object' && body !== null && 'message' in body) {
        const message = body.message;
        if (typeof message === 'string' && message.trim()) {
          return message;
        }
      }
    }
    return this.t.translate('readerEbook.translation.chapterErrorDetail');
  }
}
