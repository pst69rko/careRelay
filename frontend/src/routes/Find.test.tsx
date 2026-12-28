import { describe, expect, it } from 'vitest';
import { render, screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { http, HttpResponse } from 'msw';
import { createMemoryRouter, RouterProvider } from 'react-router';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { routes } from '../App';
import { server } from '../test/server';

function renderAt(path: string) {
  const qc = new QueryClient({ defaultOptions: { queries: { retry: false } } });
  const router = createMemoryRouter(routes, { initialEntries: [path] });
  render(
    <QueryClientProvider client={qc}>
      <RouterProvider router={router} />
    </QueryClientProvider>,
  );
}

describe('Find a time', () => {
  it('opens on the first day with a free time and shows one day, by doctor', async () => {
    const asked: (string | null)[] = [];
    server.use(
      http.get('/api/v1/slots', ({ request }) => {
        asked.push(new URL(request.url).searchParams.get('date'));
        return HttpResponse.json({
          items: [
            { id: 'a', startAt: '2027-06-14T09:00:00+05:30', endAt: '2027-06-14T09:30:00+05:30', durationMinutes: 30,
              doctorId: 'd1', doctorName: 'Dr Rao', specialty: 'General Medicine', location: 'Clinic A' },
          ],
          nextCursor: null,
          serverNow: '2027-06-10T10:00:00+05:30',
        });
      }),
    );
    renderAt('/find');
    expect(await screen.findByRole('heading', { name: 'Monday 14 June' })).toBeInTheDocument();
    expect(screen.getByRole('heading', { name: 'Dr Rao' })).toBeInTheDocument();
    expect(screen.getByRole('button', { name: /09:00 IST with Dr Rao/ })).toBeInTheDocument();
    expect(asked).toEqual(['2027-06-14']);
  });

  it('holds the chosen time and confirms it on top of the search', async () => {
    const hold = { holdId: 'h1', kind: 'HOLD', state: 'ACTIVE', slotId: 'a', patientId: 'p1', patientAlias: 'P001', priorVisitId: null, caseId: null,
      expiresAt: '2027-06-10T10:05:00+05:30', serverNow: '2027-06-10T10:00:00+05:30', startAt: '2027-06-14T09:00:00+05:30', endAt: '2027-06-14T09:30:00+05:30',
      doctorId: 'd1', doctorName: 'Dr Rao', location: 'Clinic A', currentVisit: null };
    server.use(
      http.get('/api/v1/slots', () => HttpResponse.json({ items: [], nextCursor: null, serverNow: '2027-06-10T10:00:00+05:30' })),
      http.get('/api/v1/holds/h1', () => HttpResponse.json(hold)),
      http.post('/api/v1/holds/h1/confirm', () => HttpResponse.json({ appointmentId: 'v1', status: 'BOOKED', slotId: 'a', priorVisitId: null,
        referenceCode: 'CR-4H9T-XW', startAt: hold.startAt, endAt: hold.endAt })),
    );
    renderAt('/find/hold/h1');
    const dialog = await screen.findByRole('dialog', { name: 'Monday 14 June, 09:00' });
    expect(within(dialog).getByRole('timer')).toHaveTextContent(/(5:00|4:5\d)/);
    await userEvent.click(within(dialog).getByRole('button', { name: 'Confirm visit' }));
    expect(await screen.findByRole('dialog', { name: 'You are booked' })).toHaveTextContent('CR-4H9T-XW');
  });

  it('shows the waiting-list offer when nothing matches', async () => {
    server.use(http.get('/api/v1/slots', () =>
      HttpResponse.json({ items: [], nextCursor: null, serverNow: '2027-06-10T10:00:00+05:30' })));
    renderAt('/find?doctorId=d1&date=2027-06-15');
    expect(await screen.findByRole('heading', { name: /No free times on Tuesday 15 June with Dr Rao/ })).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Join the waiting list for Dr Rao' })).toBeInTheDocument();
  });

  it('shows a retry action when the search fails', async () => {
    server.use(http.get('/api/v1/slots', () =>
      HttpResponse.json({ code: 'INTERNAL_ERROR', message: 'Something went wrong.' }, { status: 500 })));
    renderAt('/find');
    expect(await screen.findByText('Something went wrong.')).toBeInTheDocument();
    await userEvent.click(screen.getByRole('button', { name: 'Retry' }));
  });

  it('sends signed-out visitors to sign in', async () => {
    server.use(http.get('/api/v1/me', () => HttpResponse.json({ code: 'UNAUTHENTICATED' }, { status: 401 })));
    renderAt('/find');
    expect(await screen.findByRole('heading', { name: 'Sign in' })).toBeInTheDocument();
  });
});
