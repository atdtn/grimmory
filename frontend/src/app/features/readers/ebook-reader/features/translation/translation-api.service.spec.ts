import {provideHttpClient} from '@angular/common/http';
import {HttpTestingController, provideHttpClientTesting} from '@angular/common/http/testing';
import {TestBed} from '@angular/core/testing';
import {afterEach, beforeEach, describe, expect, it} from 'vitest';

import {TranslationApiService} from './translation-api.service';

describe('TranslationApiService', () => {
  let service: TranslationApiService;
  let httpTestingController: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [provideHttpClient(), provideHttpClientTesting(), TranslationApiService],
    });
    service = TestBed.inject(TranslationApiService);
    httpTestingController = TestBed.inject(HttpTestingController);
  });

  afterEach(() => {
    httpTestingController.verify();
    TestBed.resetTestingModule();
  });

  it('posts texts to the book-scoped translation endpoint', () => {
    service.translate(7, 11, ['Hello'], false).subscribe();

    const request = httpTestingController.expectOne(req =>
      req.method === 'POST' && req.url.endsWith('/api/v1/books/7/files/11/translations')
    );
    expect(request.request.body).toEqual({
      texts: ['Hello'],
      sourceLang: 'EN',
      targetLang: 'RU',
      align: false,
    });
    request.flush({items: [{index: 0, text: 'Привет', cached: false}]});
  });
});
