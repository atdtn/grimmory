import {inject, Service} from '@angular/core';
import {HttpClient} from '@angular/common/http';
import {Observable} from 'rxjs';
import {API_CONFIG} from '../../../../../core/config/api-config';

export interface TranslationAlignmentSegment {
  text: string;
  sourceId: number | null;
}

export interface TranslationAlignment {
  sourceWords: { id: number; start: number; end: number; text: string }[];
  segments: TranslationAlignmentSegment[];
}

export interface TranslationItem {
  index: number;
  sourceHash?: string;
  text: string;
  cached?: boolean;
  alignment?: TranslationAlignment | null;
}

export interface TranslationResponse {
  items: TranslationItem[];
}

interface TranslationRequestPayload {
  texts: string[];
  sourceLang: string | null;
  targetLang: string;
  align: boolean;
  context?: string;
}

export interface TranslateOptions {
  align?: boolean;
  /** Neighbouring text DeepL uses to disambiguate; it is neither translated nor billed. */
  context?: string | null;
  sourceLang?: string | null;
  targetLang?: string;
}

@Service()
export class TranslationApiService {
  private readonly http = inject(HttpClient);
  private readonly baseUrl = `${API_CONFIG.BASE_URL}/api/v1/books`;

  translate(
    bookId: number,
    bookFileId: number,
    texts: string[],
    {align = false, context = null, sourceLang = null, targetLang = 'RU'}: TranslateOptions = {}
  ): Observable<TranslationResponse> {
    const payload: TranslationRequestPayload = {texts, sourceLang, targetLang, align};
    if (context?.trim()) {
      payload.context = context;
    }
    return this.http.post<TranslationResponse>(
      `${this.baseUrl}/${bookId}/files/${bookFileId}/translations`,
      payload
    );
  }
}
