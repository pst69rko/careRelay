import { describe, expect, it } from 'vitest';
import { render, screen } from '@testing-library/react';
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
  it('groups free times by clinic-local day and shows IST', async () => {
    server.use(
      http.get('/api/v1/slots', () =>
        HttpResponse.json({
          items: [
            { id: 'a', startAt: '2027-06-14T09:00:00+05:30', endAt: '2027-06-14T09:30:00+05:30', durationMinutes: 30,
              doctorId: 'd1', doctorName: 'Dr Rao', specialty: 'General Medicine', location: 'Clinic A' },
            { id: 'b', startAt: '2027-06-15T11:00:00+05:30', endAt: '2027-06-15T11:30:00+05:30', durationMinutes: 30,
              doctorId: 'd1', doctorName: 'Dr Rao', specialty: 'General Medicine', location: 'Clinic A' },
          ],
          nextCursor: null,
          serverNow: '2027-06-10T10:00:00+05:30',
        })),
    );
    renderAt('/find');
    expect(await screen.findByRole('heading', { name: 'Monday 14 June' })).toBeInTheDocument();
    expect(screen.getByRole('heading', { name: 'Tuesday 15 June' })).toBeInTheDocument();
    expect(screen.getByRole('button', { name: /09:00 IST with Dr Rao/ })).toBeInTheDocument();
  });

  it('shows the waiting-list offer when nothing matches', async () => {
    server.use(http.get('/api/v1/slots', () =>
      HttpResponse.json({ items: [], nextCursor: null, serverNow: '2027-06-10T10:00:00+05:30' })));
    renderAt('/find?doctorId=d1&date=2027-06-15');
    expect(await screen.findByRole('heading', { name: /No times match on Tuesday 15 June with Dr Rao/ })).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Join the waiting list for Dr Rao' })).toBeInTheDocument();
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
