import {provideHttpClient} from '@angular/common/http';
import {HttpTestingController, provideHttpClientTesting} from '@angular/common/http/testing';
import {TestBed} from '@angular/core/testing';
import {afterEach, beforeEach, describe, expect, it} from 'vitest';

import {TranslationSettingsService} from './translation-settings.service';

describe('TranslationSettingsService', () => {
  let service: TranslationSettingsService;
  let httpTestingController: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        TranslationSettingsService,
      ],
    });

    service = TestBed.inject(TranslationSettingsService);
    httpTestingController = TestBed.inject(HttpTestingController);
  });

  afterEach(() => {
    httpTestingController.verify();
    TestBed.resetTestingModule();
  });

  it('loads only the configured flag, never the key', () => {
    let responseBody: unknown;

    service.getSettings().subscribe(response => {
      responseBody = response;
    });

    const request = httpTestingController.expectOne(req =>
      req.method === 'GET' && req.url.endsWith('/api/v1/translation-settings')
    );
    request.flush({configured: true});

    expect(responseBody).toEqual({configured: true});
  });

  it('sends the new key as a write-only request', () => {
    const payload = {deeplApiKey: 'next-key'};

    service.updateSettings(payload).subscribe();

    const request = httpTestingController.expectOne(req =>
      req.method === 'PUT' && req.url.endsWith('/api/v1/translation-settings')
    );
    expect(request.request.body).toEqual(payload);
    request.flush({configured: true});
  });
});
