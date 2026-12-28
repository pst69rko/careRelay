import { describe, expect, it, vi } from 'vitest';
import { render, screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { Calendar, DateField } from './Calendar';

describe('Calendar', () => {
  it('opens from a date field, and closes when a day is chosen', async () => {
    const onPick = vi.fn();
    render(<DateField label="Day" value="2027-06-14" onPick={onPick} />);
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
    await userEvent.click(screen.getByRole('button', { name: /Day Mon 14 June/ }));
    await userEvent.click(await screen.findByRole('button', { name: 'Thursday 17 June' }));
    expect(onPick).toHaveBeenCalledWith('2027-06-17', '2027-06-17');
    expect(screen.getByRole('button', { name: /Day Mon 14 June/ })).toHaveAttribute('aria-expanded', 'false');
  });

  it('says how many times are free and refuses days without any', async () => {
    const onPick = vi.fn();
    render(<Calendar value="2027-06-14" free={new Map([['2027-06-14', 5], ['2027-06-16', 1]])} onPick={onPick} />);
    expect(screen.getByRole('button', { name: 'Wednesday 16 June, 1 free time' })).toBeInTheDocument();
    await userEvent.click(screen.getByRole('button', { name: 'Tuesday 15 June, no free times' }));
    expect(onPick).not.toHaveBeenCalled();
  });

  it('takes the first and then the last day of a range', async () => {
    const onPick = vi.fn();
    render(<Calendar range value="2027-06-14" to="2027-06-14" onPick={onPick} />);
    await userEvent.click(screen.getByRole('button', { name: 'Monday 21 June' }));
    expect(onPick).not.toHaveBeenCalled();
    await userEvent.click(screen.getByRole('button', { name: 'Tuesday 22 June' }));
    expect(onPick).toHaveBeenCalledWith('2027-06-21', '2027-06-22');
  });

  it('moves by keyboard, across months too', async () => {
    const onPick = vi.fn();
    render(<Calendar value="2027-06-29" onPick={onPick} />);
    screen.getByRole('button', { name: 'Tuesday 29 June' }).focus();
    await userEvent.keyboard('{ArrowDown}');
    expect(screen.getByRole('button', { name: 'Tuesday 6 July' })).toHaveFocus();
    await userEvent.keyboard('{Enter}');
    expect(onPick).toHaveBeenCalledWith('2027-07-06', '2027-07-06');
  });
});
