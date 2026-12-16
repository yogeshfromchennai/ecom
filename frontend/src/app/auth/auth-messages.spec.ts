import { HttpErrorResponse } from '@angular/common/http';
import { TimeoutError } from 'rxjs';
import { describeAuthError, describeShopError } from './auth-messages';

const http = (status: number, error: unknown = null) => new HttpErrorResponse({ status, error, url: '/api/x' });

describe('describeAuthError (REQ-003 error handling table)', () => {
  // REQ-003 AC-3
  it('login 401 is the fixed text whatever the body says', () => {
    expect(describeAuthError(http(401, { error: 'something else' }), 'login')).toBe('Invalid username or password');
  });

  // REQ-003 AC-5 AC-6
  it.each([
    [400, 'Username must be 3-32 characters: letters, digits, . _ -'],
    [409, 'Username already taken'],
    [429, 'Too many requests'],
    [503, 'Service unavailable'],
  ])('status %i shows the body error text', (status, text) => {
    expect(describeAuthError(http(status, { error: text }), 'register')).toBe(text);
    expect(describeAuthError(http(status, { error: text }), 'login')).toBe(text);
  });

  // REQ-003 AC-6
  it.each([
    [500, null],
    [502, '<html><body>Bad Gateway</body></html>'],
    [504, '<html>timeout</html>'],
    [500, { error: 42 }],
    [0, null],
  ])('status %i without a string error gives Backend error', (status, body) => {
    expect(describeAuthError(http(status, body), 'login')).toBe(`Backend error (${status})`);
  });

  // REQ-003 AC-6 (10 s timeout)
  it('timeout gives Backend error (0)', () => {
    expect(describeAuthError(new TimeoutError(), 'login')).toBe('Backend error (0)');
  });

  // REQ-003 SEC-5: server text is cut to 200 characters
  it('cuts long server text to 200 characters', () => {
    const msg = describeAuthError(http(400, { error: 'x'.repeat(500) }), 'register');
    expect(msg.length).toBeLessThanOrEqual(200);
  });
});

describe('describeShopError (REQ-003 AC-20)', () => {
  it.each([400, 404, 409, 502])('status %i shows the body error text', status => {
    expect(describeShopError(http(status, { error: 'cart unavailable' }))).toBe('cart unavailable');
  });

  it('ignores an HTML body on 502', () => {
    expect(describeShopError(http(502, '<html>Bad Gateway</html>'))).toBe('Backend error (502)');
  });

  it('keeps today wording when there is no error text', () => {
    expect(describeShopError(http(500))).toBe('Backend error (500)');
  });
});
