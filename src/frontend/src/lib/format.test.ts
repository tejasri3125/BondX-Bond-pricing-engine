import { describe, expect, it } from 'vitest';
import { bp, fixed, grouped, pct, shiftDecimal } from './format';
import { escapeCsv, parseBidLines, toCsv } from './csv';

describe('fixed (string-based half-even rounding)', () => {
  it('rounds half to even without float artefacts', () => {
    expect(fixed('2.675', 2)).toBe('2.68'); // float would give 2.67
    expect(fixed('2.665', 2)).toBe('2.66');
    expect(fixed('2.6651', 2)).toBe('2.67');
    expect(fixed('99.9999995', 6)).toBe('100.000000');
    expect(fixed('-0.0000001', 4)).toBe('0.0000');
    expect(fixed('123', 2)).toBe('123.00');
  });
  it('keeps digits a double cannot', () => {
    expect(fixed('123456789012345678.125', 2)).toBe('123456789012345678.12');
  });
});

describe('rate formatting', () => {
  it('shifts decimals exactly', () => {
    expect(shiftDecimal('0.0525', 2)).toBe('5.25');
    expect(shiftDecimal('-0.005', 4)).toBe('-50');
    expect(pct('0.0502')).toBe('5.0200%');
    expect(bp('0.0015')).toBe('15.0 bp');
  });
  it('groups thousands', () => {
    expect(grouped('1234567.891', 2)).toBe('1,234,567.89');
    expect(grouped('-1000', 0)).toBe('-1,000');
  });
});

describe('csv', () => {
  it('escapes and serialises', () => {
    expect(escapeCsv('a,b')).toBe('"a,b"');
    expect(escapeCsv('say "hi"')).toBe('"say ""hi"""');
    expect(toCsv([{ a: 1, b: 'x' }], ['a', 'b'])).toBe('a,b\n1,x\n');
  });
  it('parses bid books and reports bad lines', () => {
    const r = parseBidLines('price,quantity\n100.5,300\n100;400\nbad line\n');
    expect(r.bids).toEqual([{ price: '100.5', quantity: '300' }, { price: '100', quantity: '400' }]);
    expect(r.errors).toHaveLength(1);
  });
});
