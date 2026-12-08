import {provideHttpClient} from '@angular/common/http';
import {HttpTestingController, provideHttpClientTesting} from '@angular/common/http/testing';
import {TestBed} from '@angular/core/testing';
import {MessageService} from '@openng/optimus-ui/api';
import {TranslocoService} from '@jsverse/transloco';
import {afterEach, beforeEach, describe, expect, it, vi} from 'vitest';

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
  let translationAvailable = true;
  const messageService = {add: vi.fn()};
  const transloco = {translate: vi.fn((key: string) => key)};

  beforeEach(() => {
    translationEnabled = true;
    translationAvailable = true;
    messageService.add.mockClear();
    transloco.translate.mockClear();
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
        {provide: MessageService, useValue: messageService},
        {provide: TranslocoService, useValue: transloco},
      ],
    });

    service = TestBed.inject(ChapterTranslationService);
    httpTestingController = TestBed.inject(HttpTestingController);
    service.initialize(7, 11, () => translationAvailable);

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

  it('skips paragraphs that contain no letters', () => {
    doc.body.innerHTML = '<p>***</p><p>Hello</p><p>1</p>';

    service.onSectionLoad(doc);

    const request = httpTestingController.expectOne(req => req.method === 'POST');
    expect((request.request.body as { texts: string[] }).texts).toEqual(['Hello']);
    request.flush({items: [{index: 0, text: 'Привет'}]});
  });

  it('does nothing when translation is disabled', () => {
    translationEnabled = false;

    service.onSectionLoad(doc);

    httpTestingController.expectNone(req => req.method === 'POST');
  });

  it('does not translate a section when translation is not configured', () => {
    translationAvailable = false;

    service.onSectionLoad(doc);

    httpTestingController.expectNone(req => req.method === 'POST');
  });

  it('keeps translations hidden while translation is unavailable', () => {
    translationAvailable = false;

    service.setEnabled(doc, true);

    expect(service.status()).toBe('idle');
    expect(doc.querySelector(`.${TRANSLATION_BLOCK_CLASS}`)).toBeNull();
    httpTestingController.expectNone(req => req.method === 'POST');
  });

  it('shows a non-blocking error message when a section translation fails', () => {
    service.onSectionLoad(doc);
    const request = httpTestingController.expectOne(req =>
      req.method === 'POST' && req.url.endsWith('/api/v1/books/7/files/11/translations')
    );

    request.flush({message: 'DeepL rejected the configured API key.'}, {
      status: 400,
      statusText: 'Bad Request',
    });

    expect(service.status()).toBe('error');
    expect(messageService.add).toHaveBeenCalledWith({
      severity: 'error',
      summary: 'readerEbook.translation.chapterErrorSummary',
      detail: 'DeepL rejected the configured API key.',
    });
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
