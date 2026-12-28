import { describe, expect, it } from 'vitest';
import { addDays, dayLabel, istDate, timeIst, whenIst } from './ist';

describe('clinic time (IST)', () => {
  it('formats in Asia/Kolkata whatever the browser zone', () => {
    expect(timeIst('2027-06-13T18:30:00Z')).toBe('00:00');
    expect(whenIst('2027-06-14T09:00:00+05:30')).toBe('Monday 14 June, 09:00');
  });

  it('puts an early-morning IST slot on the IST date, not the UTC date', () => {
    expect(istDate('2027-06-13T18:30:00Z')).toBe('2027-06-14');
    expect(dayLabel('2027-06-14')).toBe('Monday 14 June');
  });

  it('steps clinic dates across months', () => {
    expect(addDays('2027-06-30', 1)).toBe('2027-07-01');
    expect(addDays('2027-03-01', -1)).toBe('2027-02-28');
  });
});
