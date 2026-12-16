import { safeReturnUrl } from './return-url';

describe('safeReturnUrl (REQ-003 AC-17, SEC-6)', () => {
  // REQ-003 AC-17
  it.each([
    'https://evil.example',
    '//evil.example',
    'javascript:alert(1)',
    '/unknown/path',
    '/login',
    '/register',
    '/\\evil.example',
    '%2F%2Fevil.example',
    '/%2F%2Fevil.example',
    '',
    undefined,
    null,
    42,
    {},
  ])('falls back to / for crafted target %j', raw => {
    expect(safeReturnUrl(raw)).toBe('/');
  });

  // REQ-003 AC-14 AC-9
  it('keeps the known shop path', () => {
    expect(safeReturnUrl('/')).toBe('/');
  });

  // REQ-003 AC-17: only the text before ? or # counts, the query is dropped
  it.each(['/?x=1', '/#frag'])('drops query and fragment of %s', raw => {
    expect(safeReturnUrl(raw)).toBe('/');
  });

  it('does not let a query smuggle in another path', () => {
    expect(safeReturnUrl('/login?returnUrl=/')).toBe('/');
  });
});
