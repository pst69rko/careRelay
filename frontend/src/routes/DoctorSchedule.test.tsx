import { describe, expect, it } from 'vitest';
import { render, screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { delay, http, HttpResponse } from 'msw';
import { createMemoryRouter, RouterProvider } from 'react-router';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { routes } from '../App';
import { ME, server } from '../test/server';

const NOW = '2027-06-10T10:00:00+05:30';
const slot = (date: string, time: string, status: string) => ({ id: `${date}-${time}`, startAt: `${date}T${time}:00+05:30`, endAt: `${date}T${time}:59+05:30`, status });
const visit = (date: string, time: string, patientAlias: string) => ({ appointmentId: `v-${time}`, startAt: `${date}T${time}:00+05:30`, endAt: `${date}T${time}:59+05:30`,
  patientAlias, status: 'BOOKED', version: 0, flags: [] });
const rules = [1, 2, 3, 4, 5].map((weekday) => ({ weekday, localStart: '09:00:00', localEnd: '12:00:00', effectiveFrom: '2027-06-01', effectiveTo: null, durationMinutes: 30, locationId: 'l1', breaks: [] }));

function open() {
  server.use(
    http.get('/api/v1/me', () => HttpResponse.json({ ...ME, role: 'DOCTOR', login: 'rao', profile: { doctorId: 'd1', displayName: 'Dr Rao' }, serverNow: NOW })),
    http.get('/api/v1/roster', ({ request }) => {
      const date = new URL(request.url).searchParams.get('date')!;
      return HttpResponse.json({ doctorId: 'd1', doctorName: 'Dr Rao', date, serverNow: NOW, items: date === '2027-06-17' ? [visit(date, '09:30', 'P007')] : [visit(date, '11:00', 'P001')] });
    }),
    http.get('/api/v1/doctors/d1/slots', ({ request }) => {
      const date = new URL(request.url).searchParams.get('date')!;
      return HttpResponse.json({ doctorId: 'd1', date, serverNow: NOW, items: [slot(date, '09:30', date === '2027-06-17' ? 'BOOKED' : 'AVAILABLE'), slot(date, '11:00', date === '2027-06-17' ? 'AVAILABLE' : 'BOOKED')] });
    }),
    http.get('/api/v1/doctors/d1/schedule', () => HttpResponse.json({ doctorId: 'd1', scheduleVersion: 4, defaultDurationMinutes: 30, rules, exceptions: [] })),
  );
  const qc = new QueryClient({ defaultOptions: { queries: { retry: false } } });
  render(<QueryClientProvider client={qc}><RouterProvider router={createMemoryRouter(routes, { initialEntries: ['/doctor/schedule'] })} /></QueryClientProvider>);
}

describe('My schedule', () => {
  it('shows one day, and the day chosen in the open calendar replaces it', async () => {
    open();
    expect(await screen.findByRole('button', { name: /11:00 P001/ })).toBeInTheDocument();
    await userEvent.click(screen.getByRole('button', { name: 'Thursday 17 June' }));
    expect(await screen.findByRole('button', { name: /09:30 P007/ })).toBeInTheDocument();
    expect(screen.queryByText('P001')).not.toBeInTheDocument();
    expect(screen.getByText('Still free: 11:00')).toBeInTheDocument();
  });

  it('publishes weekly hours against the version that was read', async () => {
    let sent: { ifMatch: string | null; rules: typeof rules } | undefined;
    server.use(
      http.post('/api/v1/doctors/d1/schedule/preview', () => HttpResponse.json({ added: [], retired: [{ startAt: NOW }], conflicts: [], affectedBookings: 0, unchanged: 9 })),
      http.put('/api/v1/doctors/d1/schedule', async ({ request }) => {
        sent = { ifMatch: request.headers.get('If-Match'), rules: ((await request.json()) as { rules: typeof rules }).rules };
        return HttpResponse.json({ scheduleVersion: 5, added: 0, retired: 1, unchanged: 9 });
      }),
    );
    open();
    await userEvent.click(await screen.findByRole('button', { name: 'Edit hours' }));
    const panel = await screen.findByRole('dialog', { name: 'Weekly hours' });
    await userEvent.click(within(panel).getByRole('switch', { name: 'Friday' }));
    expect(await within(panel).findByText(/0 free times added, 1 removed/)).toBeInTheDocument();
    const publish = within(panel).getByRole('button', { name: 'Publish hours' });
    await expect.poll(() => publish.hasAttribute('disabled')).toBe(false);
    await userEvent.click(publish);
    expect(await screen.findByText('Hours published.')).toBeInTheDocument();
    expect(sent?.ifMatch).toBe('"4"');
    expect(sent?.rules.filter((r) => r.effectiveTo === null).map((r) => r.weekday)).toEqual([1, 2, 3, 4]);
  });

  it('does not publish hours that would lose a booked time', async () => {
    server.use(http.post('/api/v1/doctors/d1/schedule/preview', async () => {
      await delay(10);
      return HttpResponse.json({ added: [], retired: [], conflicts: [{ startAt: '2027-06-18T09:00:00+05:30', status: 'BOOKED' }], affectedBookings: 1, unchanged: 9 });
    }));
    open();
    await userEvent.click(await screen.findByRole('button', { name: 'Edit hours' }));
    expect(await screen.findByText(/1 time already taken by patients would be lost: Fri 18 June, 09:00/)).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Publish hours' })).toBeDisabled();
  });
});
