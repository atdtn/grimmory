import {inject, Service, signal} from '@angular/core';
import {concatMap, from, map, Subscription, tap} from 'rxjs';
import {MessageService} from '@openng/optimus-ui/api';
import {TranslocoService} from '@jsverse/transloco';
import {TranslationApiService} from './translation-api.service';
import {TranslationDomService} from './translation-dom.service';
import {extractParagraphs, ParagraphExtraction} from './paragraph-text.util';
import {isLikelyTargetLanguage} from './language.util';
import {ReaderStateService} from '../../state/reader-state.service';

export type ChapterTranslationStatus = 'idle' | 'loading' | 'done' | 'error';

@Service()
export class ChapterTranslationService {
  private static readonly MAX_PARAGRAPHS_PER_REQUEST = 50;

  private readonly api = inject(TranslationApiService);
  private readonly dom = inject(TranslationDomService);
  private readonly stateService = inject(ReaderStateService);
  private readonly messageService = inject(MessageService);
  private readonly t = inject(TranslocoService);

  readonly status = signal<ChapterTranslationStatus>('idle');

  private bookId = 0;
  private bookFileId = 0;
  private generation = 0;
  private subscription: Subscription | null = null;
  private available: () => boolean = () => true;

  initialize(bookId: number, bookFileId: number, available: () => boolean = () => true): void {
    this.bookId = bookId;
    this.bookFileId = bookFileId;
    this.available = available;
  }

  onSectionLoad(doc: Document | null | undefined): void {
    if (!doc || !this.stateService.state().translationEnabled || !this.available()) {
      return;
    }
    this.translateDocument(doc);
  }

  setEnabled(doc: Document | null, enabled: boolean): void {
    if (!doc) {
      return;
    }
    if (!enabled || !this.available()) {
      this.cancel();
      this.dom.setVisible(doc, false);
      this.status.set('idle');
      return;
    }
    this.translateDocument(doc);
  }

  reset(): void {
    this.cancel();
    this.generation = 0;
    this.status.set('idle');
  }

  private translateDocument(doc: Document): void {
    this.cancel();
    const generation = ++this.generation;
    const paragraphs = extractParagraphs(doc)
      .filter(paragraph => /\p{L}/u.test(paragraph.text) && !isLikelyTargetLanguage(paragraph.text));
    if (paragraphs.length === 0) {
      this.status.set('done');
      return;
    }

    this.dom.setVisible(doc, true);
    this.status.set('loading');

    const batches = this.batches(paragraphs);
    this.subscription = from(batches).pipe(
      concatMap(batch => this.api.translate(
        this.bookId,
        this.bookFileId,
        batch.map(paragraph => paragraph.text),
        true
      ).pipe(map(response => ({batch, response})))),
      tap({error: (error: unknown) => {
        this.status.set('error');
        this.showError(error);
      }})
    ).subscribe({
      next: ({batch, response}) => {
        if (generation !== this.generation || !doc.isConnected) {
          return;
        }
        for (const item of response.items) {
          const paragraph = batch[item.index];
          if (paragraph && item.text) {
            this.dom.setTranslation(paragraph, item.text, item.alignment ?? null);
          }
        }
      },
      complete: () => {
        if (generation === this.generation) {
          this.status.set('done');
        }
      },
      error: () => undefined,
    });
  }

  private batches(paragraphs: ParagraphExtraction[]): ParagraphExtraction[][] {
    const batches: ParagraphExtraction[][] = [];
    for (let start = 0; start < paragraphs.length; start += ChapterTranslationService.MAX_PARAGRAPHS_PER_REQUEST) {
      batches.push(paragraphs.slice(start, start + ChapterTranslationService.MAX_PARAGRAPHS_PER_REQUEST));
    }
    return batches;
  }

  private cancel(): void {
    this.subscription?.unsubscribe();
    this.subscription = null;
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
