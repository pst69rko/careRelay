import { describe, expect, it } from 'vitest';
import { dayLabel, groupByIstDate, istDate, nextIstDates, rangeIst, timeIst } from './ist';

describe('clinic time (IST)', () => {
  it('formats in Asia/Kolkata whatever the browser zone', () => {
    expect(timeIst('2027-06-13T18:30:00Z')).toBe('00:00');
    expect(rangeIst('2027-06-14T09:00:00+05:30', '2027-06-14T09:30:00+05:30')).toBe('09:00-09:30 IST');
  });

  it('puts an early-morning IST slot on the IST date, not the UTC date', () => {
    expect(istDate('2027-06-13T18:30:00Z')).toBe('2027-06-14');
    expect(dayLabel('2027-06-14')).toBe('Monday 14 June');
  });

  it('groups slots by IST day in order', () => {
    const groups = groupByIstDate([
      { startAt: '2027-06-13T18:30:00Z' },
      { startAt: '2027-06-14T09:00:00+05:30' },
      { startAt: '2027-06-15T09:00:00+05:30' },
    ]);
    expect(groups.map(([d, l]) => [d, l.length])).toEqual([['2027-06-14', 2], ['2027-06-15', 1]]);
  });

  it('lists the next days from server time', () => {
    expect(nextIstDates(3, new Date('2027-06-10T20:00:00Z'))).toEqual(['2027-06-11', '2027-06-12', '2027-06-13']);
  });
});
