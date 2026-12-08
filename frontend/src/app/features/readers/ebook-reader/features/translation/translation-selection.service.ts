import {inject, Service, signal} from '@angular/core';
import {TranslocoService} from '@jsverse/transloco';
import {Subject, map, switchMap, catchError, of, tap} from 'rxjs';
import {TranslationApiService} from './translation-api.service';

export interface TranslationPopoverState {
  visible: boolean;
  loading: boolean;
  text: string;
  error: string | null;
  position: { x: number; y: number };
  showBelow: boolean;
}

interface TranslationRequest {
  bookId: number;
  bookFileId: number;
  text: string;
}

const initialState: TranslationPopoverState = {
  visible: false,
  loading: false,
  text: '',
  error: null,
  position: {x: 0, y: 0},
  showBelow: false,
};

@Service()
export class TranslationSelectionService {
  private readonly api = inject(TranslationApiService);
  private readonly t = inject(TranslocoService);
  private readonly requests = new Subject<TranslationRequest>();

  private readonly _state = signal<TranslationPopoverState>(initialState);
  readonly state = this._state.asReadonly();

  constructor() {
    this.requests.pipe(
      switchMap(request => this.api.translate(request.bookId, request.bookFileId, [request.text]).pipe(
        map(response => ({ok: true as const, text: response.items[0]?.text ?? ''})),
        catchError(error => of({ok: false as const, message: this.extractError(error)}))
      )),
      tap(result => this._state.update(state => ({
        ...state,
        loading: false,
        text: result.ok ? result.text : '',
        error: result.ok ? null : result.message,
      })))
    ).subscribe();
  }

  translate(
    bookId: number,
    bookFileId: number,
    text: string,
    position?: { x: number; y: number },
    showBelow?: boolean
  ): void {
    const selection = text.trim();
    if (!selection) {
      return;
    }

    this._state.set({
      ...initialState,
      visible: true,
      loading: true,
      position: position ?? {x: 0, y: 0},
      showBelow: showBelow ?? false,
    });
    this.requests.next({bookId, bookFileId, text: selection});
  }

  dismiss(): void {
    this._state.update(state => ({...state, visible: false, loading: false}));
  }

  private extractError(error: unknown): string {
    const body = (error as { error?: { message?: string } | string } | null)?.error;
    if (typeof body === 'string' && body.trim()) {
      return body;
    }
    if (body && typeof body === 'object' && typeof body.message === 'string') {
      return body.message;
    }
    return this.t.translate('readerEbook.translation.chapterErrorDetail');
  }
}
