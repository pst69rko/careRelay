import { describe, expect, it } from 'vitest';
import { render, screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { http, HttpResponse } from 'msw';
import { createMemoryRouter, RouterProvider } from 'react-router';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { routes } from '../../App';
import { server } from '../../test/server';

function renderAt(path: string) {
  const qc = new QueryClient({ defaultOptions: { queries: { retry: false } } });
  render(
    <QueryClientProvider client={qc}>
      <RouterProvider router={createMemoryRouter(routes, { initialEntries: [path] })} />
    </QueryClientProvider>,
  );
}

/** Server time is 10:10 IST while the device clock is whatever the test machine says. */
const SERVER_NOW = '2027-06-10T10:10:00+05:30';

function offer(status: string, expiresAt = '2027-06-10T10:20:00+05:30') {
  return {
    id: 'o1', status, type: 'EARLIER', channel: 'INBOX', offeredAt: SERVER_NOW, expiresAt,
    startAt: '2027-06-10T11:30:00+05:30', endAt: '2027-06-10T12:00:00+05:30', durationMinutes: 30,
    doctorId: 'd1', doctorName: 'Dr Rao', location: 'Clinic A', patientAlias: 'P012',
    currentVisit: { id: 'v1', startAt: '2027-06-24T12:00:00+05:30', endAt: '2027-06-24T12:30:00+05:30', status: 'BOOKED', referenceCode: 'CR-7K2M-QX' },
    resultingVisitId: null, version: 0, serverNow: SERVER_NOW,
  };
}

describe('Offer page', () => {
  it('counts down by server time, not the device clock, and keeps the current visit visible', async () => {
    server.use(http.get('/api/v1/offers/o1', () => HttpResponse.json(offer('PENDING'))));
    renderAt('/inbox/offers/o1');
    expect(await screen.findByRole('heading', { name: 'Dr Rao can see you today at 11:30' })).toBeInTheDocument();
    const timer = screen.getByRole('timer');
    expect(timer).toHaveTextContent(/(10:00|9:5\d)/); // ten minutes left on the server's clock
    expect(screen.getByText(/CR-7K2M-QX/)).toBeInTheDocument();
  });

  it('accepts with an Idempotency-Key and shows the new reference', async () => {
    let key: string | null = null;
    server.use(
      http.get('/api/v1/offers/o1', () => HttpResponse.json(offer('PENDING'))),
      http.post('/api/v1/offers/o1/reply', ({ request }) => {
        key = request.headers.get('Idempotency-Key');
        return HttpResponse.json({ offerId: 'o1', status: 'ACCEPTED', appointmentId: 'v2', referenceCode: 'CR-ABCD-EF' });
      }),
    );
    renderAt('/inbox/offers/o1');
    await userEvent.click(await screen.findByRole('button', { name: 'Yes, take 11:30' }));
    expect(await screen.findByText(/CR-ABCD-EF/)).toBeInTheDocument();
    expect(key).toBeTruthy();
  });

  it('an ended offer cannot be answered and says the appointment is unchanged', async () => {
    server.use(http.get('/api/v1/offers/o1', () => HttpResponse.json(offer('EXPIRED'))));
    renderAt('/inbox/offers/o1');
    expect(await screen.findByRole('heading', { name: 'This offer has ended' })).toBeInTheDocument();
    expect(screen.getByText('Your visit on Thursday 24 June at 12:00 has not changed.')).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Yes, take 11:30' })).not.toBeInTheDocument();
  });

  it('a late reply refused by the server is shown, not hidden', async () => {
    server.use(
      http.get('/api/v1/offers/o1', () => HttpResponse.json(offer('PENDING'))),
      http.post('/api/v1/offers/o1/reply', () => HttpResponse.json(
        { code: 'OFFER_EXPIRED', message: 'This offer has ended. Your current appointment is unchanged.' }, { status: 409 })),
    );
    renderAt('/inbox/offers/o1');
    await userEvent.click(await screen.findByRole('button', { name: 'Yes, take 11:30' }));
    expect(await screen.findAllByText(/This offer has ended/)).not.toHaveLength(0);
  });
});
