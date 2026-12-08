import {provideHttpClient} from '@angular/common/http';
import {HttpTestingController, provideHttpClientTesting} from '@angular/common/http/testing';
import {TestBed} from '@angular/core/testing';
import {afterEach, beforeEach, describe, expect, it} from 'vitest';

import {ReaderStateService} from '../../state/reader-state.service';
import {ChapterTranslationService} from './chapter-translation.service';
import {TranslationApiService} from './translation-api.service';
import {TranslationDomService} from './translation-dom.service';
import {TRANSLATION_BLOCK_CLASS} from './paragraph-text.util';

describe('ChapterTranslationService', () => {
  let service: ChapterTranslationService;
  let httpTestingController: HttpTestingController;
  let doc: Document;
  let translationEnabled = true;

  beforeEach(() => {
    translationEnabled = true;
    TestBed.configureTestingModule({
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        TranslationApiService,
        TranslationDomService,
        ChapterTranslationService,
        {
          provide: ReaderStateService,
          useValue: {state: () => ({translationEnabled})},
        },
      ],
    });

    service = TestBed.inject(ChapterTranslationService);
    httpTestingController = TestBed.inject(HttpTestingController);
    service.initialize(7, 11);

    doc = document.implementation.createHTMLDocument('book');
    doc.body.innerHTML = '<p>Hello world</p><p>Second paragraph</p>';
    Object.defineProperty(doc, 'isConnected', {value: true, configurable: true});
  });

  afterEach(() => {
    httpTestingController.verify();
    TestBed.resetTestingModule();
  });

  it('translates visible paragraphs and injects blocks when enabled', () => {
    service.onSectionLoad(doc);

    const request = httpTestingController.expectOne(req =>
      req.method === 'POST' && req.url.endsWith('/api/v1/books/7/files/11/translations')
    );
    expect((request.request.body as { texts: string[] }).texts).toEqual(['Hello world', 'Second paragraph']);
    request.flush({
      items: [
        {index: 0, text: 'Привет мир'},
        {index: 1, text: 'Второй абзац'},
      ],
    });

    const blocks = doc.querySelectorAll(`.${TRANSLATION_BLOCK_CLASS}`);
    expect(blocks).toHaveLength(2);
    expect(blocks[0].textContent).toBe('Привет мир');
    expect(service.status()).toBe('done');
  });

  it('does nothing when translation is disabled', () => {
    translationEnabled = false;

    service.onSectionLoad(doc);

    httpTestingController.expectNone(req => req.method === 'POST');
  });

  it('cancels the previous section request when a new section loads', () => {
    service.onSectionLoad(doc);
    const first = httpTestingController.match(req => req.method === 'POST')[0];

    const nextDoc = document.implementation.createHTMLDocument('next');
    nextDoc.body.innerHTML = '<p>Next</p>';
    Object.defineProperty(nextDoc, 'isConnected', {value: true, configurable: true});
    service.onSectionLoad(nextDoc);

    expect(first.cancelled).toBe(true);
    const second = httpTestingController.match(req => req.method === 'POST')
      .find(request => !request.cancelled)!;
    second.flush({items: [{index: 0, text: 'Далее'}]});
    expect(nextDoc.querySelector(`.${TRANSLATION_BLOCK_CLASS}`)?.textContent).toBe('Далее');
  });
});
