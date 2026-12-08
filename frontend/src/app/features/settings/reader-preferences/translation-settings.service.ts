import {inject, Service} from '@angular/core';
import {HttpClient} from '@angular/common/http';
import {Observable} from 'rxjs';
import {API_CONFIG} from '../../../core/config/api-config';

export interface TranslationSettings {
  configured?: boolean;
}

export interface UpdateTranslationSettingsRequest {
  deeplApiKey: string;
}

@Service()
export class TranslationSettingsService {
  private readonly http = inject(HttpClient);
  private readonly baseUrl = `${API_CONFIG.BASE_URL}/api/v1/translation-settings`;

  getSettings(): Observable<TranslationSettings> {
    return this.http.get<TranslationSettings>(this.baseUrl);
  }

  updateSettings(settings: UpdateTranslationSettingsRequest): Observable<TranslationSettings> {
    return this.http.put<TranslationSettings>(this.baseUrl, settings);
  }
}
