import {provideHttpClient} from '@angular/common/http';
import {HttpTestingController, provideHttpClientTesting} from '@angular/common/http/testing';
import {TestBed} from '@angular/core/testing';
import {TranslocoService} from '@jsverse/transloco';
import {afterEach, beforeEach, describe, expect, it, vi} from 'vitest';

import {TranslationApiService} from './translation-api.service';
import {TranslationSelectionService} from './translation-selection.service';

describe('TranslationSelectionService', () => {
  let service: TranslationSelectionService;
  let httpTestingController: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        TranslationApiService,
        TranslationSelectionService,
        {provide: TranslocoService, useValue: {translate: vi.fn((key: string) => key)}},
      ],
    });
    service = TestBed.inject(TranslationSelectionService);
    httpTestingController = TestBed.inject(HttpTestingController);
  });

  afterEach(() => {
    httpTestingController.verify();
    TestBed.resetTestingModule();
  });

  it('shows a loading popover and then the translated text', () => {
    service.translate(7, 11, 'Hello', {x: 120, y: 200}, true);

    expect(service.state().visible).toBe(true);
    expect(service.state().loading).toBe(true);

    const request = httpTestingController.expectOne(req =>
      req.method === 'POST' && req.url.endsWith('/api/v1/books/7/files/11/translations')
    );
    request.flush({items: [{index: 0, text: 'Привет', cached: false}]});

    expect(service.state().loading).toBe(false);
    expect(service.state().text).toBe('Привет');
    expect(service.state().error).toBeNull();
  });

  it('surfaces the backend error message when translation fails', () => {
    service.translate(7, 11, 'Hello');

    const request = httpTestingController.expectOne(req => req.method === 'POST');
    request.flush({message: 'DeepL monthly translation quota is exhausted.'}, {status: 400, statusText: 'Bad Request'});

    expect(service.state().loading).toBe(false);
    expect(service.state().error).toContain('quota');
  });

  it('falls back to a localized error message when the backend sends none', () => {
    service.translate(7, 11, 'Hello');

    const request = httpTestingController.expectOne(req => req.method === 'POST');
    request.flush({}, {status: 500, statusText: 'Server Error'});

    expect(service.state().error).toBe('readerEbook.translation.chapterErrorDetail');
  });

  it('cancels the previous request when a new selection is translated', () => {
    service.translate(7, 11, 'First');
    const first = httpTestingController.match(req => req.method === 'POST')[0];

    service.translate(7, 11, 'Second');

    expect(first.cancelled).toBe(true);
    const second = httpTestingController.match(req => req.method === 'POST')
      .find(req => !req.cancelled)!;
    second.flush({items: [{index: 0, text: 'Второй'}]});

    expect(service.state().text).toBe('Второй');
  });

  it('dismisses the popover', () => {
    service.translate(7, 11, 'Hello');
    httpTestingController.match(req => req.method === 'POST')[0].flush({items: [{index: 0, text: 'Привет'}]});

    service.dismiss();

    expect(service.state().visible).toBe(false);
  });
});
