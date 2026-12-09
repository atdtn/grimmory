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
import {extractParagraphs, ParagraphExtraction, TRANSLATION_BLOCK_CLASS, TRANSLATION_HIDDEN_CLASS} from './paragraph-text.util';
import {TranslationAlignment} from './translation-api.service';

describe('ChapterTranslationService', () => {
  const alignment: TranslationAlignment = {
    sourceWords: [
      {id: 0, start: 0, end: 5, text: 'Hello'},
      {id: 1, start: 6, end: 11, text: 'world'},
    ],
    segments: [
      {text: 'Привет ', sourceId: 0},
      {text: 'мир', sourceId: 1},
    ],
  };

  let service: ChapterTranslationService;
  let dom: TranslationDomService;
  let httpTestingController: HttpTestingController;
  let doc: Document;
  let paragraphs: ParagraphExtraction[];
  let translationEnabled = true;
  let translationAvailable = true;
  const messageService = {add: vi.fn()};
  const transloco = {translate: vi.fn((key: string) => key)};

  function postRequests() {
    return httpTestingController.match(req => req.method === 'POST' && req.url.endsWith('/api/v1/books/7/files/11/translations'));
  }

  function createDoc(markup = '<p>Hello world</p><p>Second paragraph</p>'): Document {
    const created = document.implementation.createHTMLDocument('book');
    created.body.innerHTML = markup;
    Object.defineProperty(created, 'isConnected', {value: true, configurable: true});
    return created;
  }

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
    dom = TestBed.inject(TranslationDomService);
    httpTestingController = TestBed.inject(HttpTestingController);
    service.initialize(7, 11, () => translationAvailable);

    doc = createDoc();
    paragraphs = extractParagraphs(doc);
  });

  afterEach(() => {
    httpTestingController.verify();
    TestBed.resetTestingModule();
  });

  it('does not translate a section on load or toggle, only on a tap', () => {
    service.onSectionLoad(doc);
    service.setEnabled(doc, true);

    expect(postRequests()).toHaveLength(0);
    expect(doc.querySelector(`.${TRANSLATION_BLOCK_CLASS}`)).toBeNull();
    expect(service.status()).toBe('idle');
    expect(doc.documentElement.classList.contains(TRANSLATION_HIDDEN_CLASS)).toBe(false);
  });

  it('hides the section when translation is disabled', () => {
    service.onSectionLoad(doc);
    service.setEnabled(doc, false);

    expect(doc.documentElement.classList.contains(TRANSLATION_HIDDEN_CLASS)).toBe(true);
    expect(service.status()).toBe('idle');
  });

  it('translates only the requested paragraph and keeps its alignment', async () => {
    const promise = service.translateParagraph(paragraphs[0]);

    const requests = postRequests();
    expect(requests).toHaveLength(1);
    expect((requests[0].request.body as { texts: string[]; align: boolean }).texts).toEqual(['Hello world']);
    expect((requests[0].request.body as { texts: string[]; align: boolean }).align).toBe(true);
    expect((requests[0].request.body as { context?: string }).context).toBe('Second paragraph');

    requests[0].flush({items: [{index: 0, text: 'Привет мир', alignment}]});
    const translated = await promise;

    expect(translated?.element).toBe(paragraphs[0].element);
    expect(doc.querySelectorAll(`.${TRANSLATION_BLOCK_CLASS}`)).toHaveLength(1);
    expect(paragraphs[0].element.querySelector(`.${TRANSLATION_BLOCK_CLASS}`)?.textContent).toBe('Привет мир');
    expect(dom.getParagraph(paragraphs[0].element)?.alignment?.sourceWords).toHaveLength(2);
    expect(service.status()).toBe('done');
  });

  it('removes the previous paragraph as soon as the next one is requested', async () => {
    const first = service.translateParagraph(paragraphs[0]);
    postRequests()[0].flush({items: [{index: 0, text: 'Привет мир'}]});
    await first;

    const second = service.translateParagraph(paragraphs[1]);

    expect(paragraphs[0].element.querySelector(`.${TRANSLATION_BLOCK_CLASS}`)).toBeNull();
    expect(dom.getParagraph(paragraphs[0].element)).toBeNull();

    const requests = postRequests().filter(request => !request.cancelled);
    expect(requests).toHaveLength(1);
    requests[0].flush({items: [{index: 0, text: 'Второй абзац'}]});
    await second;

    expect(doc.querySelectorAll(`.${TRANSLATION_BLOCK_CLASS}`)).toHaveLength(1);
    expect(paragraphs[1].element.querySelector(`.${TRANSLATION_BLOCK_CLASS}`)?.textContent).toBe('Второй абзац');
  });

  it('reuses the active translation and the pending request for the same paragraph', async () => {
    const first = service.translateParagraph(paragraphs[0]);
    const samePending = service.translateParagraph(paragraphs[0]);

    const requests = postRequests();
    expect(requests).toHaveLength(1);
    requests[0].flush({items: [{index: 0, text: 'Привет мир'}]});

    const translated = await first;
    expect(await samePending).toBe(translated);

    const again = service.translateParagraph(paragraphs[0]);
    expect(await again).toBe(translated);
  });

  it('cancels the previous request and resolves it with null when another paragraph is tapped', async () => {
    const first = service.translateParagraph(paragraphs[0]);

    const second = service.translateParagraph(paragraphs[1]);

    const requests = postRequests();
    const firstRequest = requests[0];
    const secondRequest = requests[1];
    expect(firstRequest.cancelled).toBe(true);
    expect(await first).toBeNull();

    secondRequest.flush({items: [{index: 0, text: 'Второй абзац'}]});
    expect((await second)?.element).toBe(paragraphs[1].element);
  });

  it('cancels the pending request and clears the block when translation is disabled', async () => {
    const promise = service.translateParagraph(paragraphs[0]);
    const request = postRequests()[0];

    service.setEnabled(doc, false);

    expect(request.cancelled).toBe(true);
    expect(await promise).toBeNull();
    expect(doc.querySelector(`.${TRANSLATION_BLOCK_CLASS}`)).toBeNull();
    expect(doc.documentElement.classList.contains(TRANSLATION_HIDDEN_CLASS)).toBe(true);
    expect(service.status()).toBe('idle');
    expect(messageService.add).not.toHaveBeenCalled();
  });

  it('keeps a pending and a finished translation when a new section loads', async () => {
    const first = service.translateParagraph(paragraphs[0]);
    const request = postRequests()[0];

    const nextDoc = createDoc('<p>Next</p>');
    service.onSectionLoad(nextDoc);

    expect(request.cancelled).toBe(false);
    request.flush({items: [{index: 0, text: 'Привет мир'}]});
    const translated = await first;

    expect(translated?.element).toBe(paragraphs[0].element);
    expect(paragraphs[0].element.querySelector(`.${TRANSLATION_BLOCK_CLASS}`)?.textContent).toBe('Привет мир');

    service.onSectionLoad(nextDoc);

    expect(paragraphs[0].element.querySelector(`.${TRANSLATION_BLOCK_CLASS}`)?.textContent).toBe('Привет мир');
    expect(dom.getParagraph(paragraphs[0].element)).not.toBeNull();
    expect(service.status()).toBe('done');
  });

  it('settles a request for a detached document without leaking state', async () => {
    const promise = service.translateParagraph(paragraphs[0]);
    const request = postRequests()[0];
    Object.defineProperty(doc, 'isConnected', {value: false, configurable: true});

    service.onSectionLoad(createDoc('<p>Next</p>'));

    expect(request.cancelled).toBe(true);
    expect(await promise).toBeNull();
    expect(service.status()).toBe('idle');
    expect(paragraphs[0].element.querySelector(`.${TRANSLATION_BLOCK_CLASS}`)).toBeNull();
    expect(messageService.add).not.toHaveBeenCalled();
  });

  it('collapses a finished translation on request', async () => {
    const finished = service.translateParagraph(paragraphs[0]);
    postRequests()[0].flush({items: [{index: 0, text: 'Привет мир'}]});
    await finished;

    service.collapse(paragraphs[0].element);

    expect(paragraphs[0].element.querySelector(`.${TRANSLATION_BLOCK_CLASS}`)).toBeNull();
    expect(dom.getParagraph(paragraphs[0].element)).toBeNull();
    expect(service.status()).toBe('idle');
  });

  it('cancels a pending request when the same paragraph is collapsed', async () => {
    const pending = service.translateParagraph(paragraphs[0]);
    const request = postRequests()[0];

    service.collapse(paragraphs[0].element);

    expect(request.cancelled).toBe(true);
    expect(await pending).toBeNull();
    expect(service.status()).toBe('idle');
    expect(messageService.add).not.toHaveBeenCalled();
  });

  it('leaves another paragraph alone when collapsing a translated one', async () => {
    const finished = service.translateParagraph(paragraphs[1]);
    postRequests()[0].flush({items: [{index: 0, text: 'Второй абзац'}]});
    await finished;

    service.collapse(paragraphs[0].element);

    expect(dom.getParagraph(paragraphs[1].element)?.block.textContent).toBe('Второй абзац');
  });

  it('clears everything on reset without reviving a stale response', async () => {
    const promise = service.translateParagraph(paragraphs[0]);
    const request = postRequests()[0];

    service.reset();

    expect(request.cancelled).toBe(true);
    expect(await promise).toBeNull();
    expect(service.status()).toBe('idle');
  });

  it('cancels the pending request explicitly without touching a finished translation', async () => {
    const pending = service.translateParagraph(paragraphs[0]);
    const pendingRequest = postRequests()[0];

    service.cancelPending();

    expect(pendingRequest.cancelled).toBe(true);
    expect(await pending).toBeNull();
    expect(service.status()).toBe('idle');

    const translated = service.translateParagraph(paragraphs[0]);
    postRequests()[0].flush({items: [{index: 0, text: 'Привет мир'}]});
    await translated;

    service.cancelPending();

    expect(service.status()).toBe('done');
    expect(dom.getParagraph(paragraphs[0].element)?.block.textContent).toBe('Привет мир');
  });

  it('reports the current request error and allows another attempt', async () => {
    const promise = service.translateParagraph(paragraphs[0]);
    postRequests()[0].flush({message: 'DeepL rejected the configured API key.'}, {
      status: 400,
      statusText: 'Bad Request',
    });

    expect(await promise).toBeNull();
    expect(service.status()).toBe('error');
    expect(doc.querySelector(`.${TRANSLATION_BLOCK_CLASS}`)).toBeNull();
    expect(messageService.add).toHaveBeenCalledWith({
      severity: 'error',
      summary: 'readerEbook.translation.chapterErrorSummary',
      detail: 'DeepL rejected the configured API key.',
    });

    const retry = service.translateParagraph(paragraphs[0]);
    postRequests()[0].flush({items: [{index: 0, text: 'Привет мир'}]});
    expect((await retry)?.element).toBe(paragraphs[0].element);
  });

  it('treats an empty translation item as a request error', async () => {
    const promise = service.translateParagraph(paragraphs[0]);
    postRequests()[0].flush({items: []});

    expect(await promise).toBeNull();
    expect(service.status()).toBe('error');
    expect(doc.querySelector(`.${TRANSLATION_BLOCK_CLASS}`)).toBeNull();
    expect(messageService.add).toHaveBeenCalledWith({
      severity: 'error',
      summary: 'readerEbook.translation.chapterErrorSummary',
      detail: 'readerEbook.translation.chapterErrorDetail',
    });
  });

  it('skips paragraphs without letters or already in the target language', async () => {
    const mixed = createDoc('<p>***</p><p>Привет</p>');
    const [symbols, russian] = extractParagraphs(mixed);

    expect(await service.translateParagraph(symbols)).toBeNull();
    expect(await service.translateParagraph(russian)).toBeNull();

    expect(postRequests()).toHaveLength(0);
    expect(mixed.querySelector(`.${TRANSLATION_BLOCK_CLASS}`)).toBeNull();
  });

  it('skips translation when disabled, unavailable or disconnected', async () => {
    translationEnabled = false;
    expect(await service.translateParagraph(paragraphs[0])).toBeNull();

    translationEnabled = true;
    translationAvailable = false;
    expect(await service.translateParagraph(paragraphs[0])).toBeNull();

    translationAvailable = true;
    Object.defineProperty(doc, 'isConnected', {value: false, configurable: true});
    expect(await service.translateParagraph(paragraphs[0])).toBeNull();

    expect(postRequests()).toHaveLength(0);
  });
});
