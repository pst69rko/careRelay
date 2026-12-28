import { describe, expect, it } from 'vitest';
import { cleanup, render, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { http, HttpResponse } from 'msw';
import { createMemoryRouter, RouterProvider } from 'react-router';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { routes } from '../App';
import type { Me } from '../api/types';
import { ME, server } from '../test/server';
import { waysToBook } from './public/Search';

const now = '2027-06-10T10:00:00+05:30';
const ADMIN = { ...ME, role: 'ADMIN', login: 'reception', profile: {} } as unknown as Me;
const ASHA = { id: 'p9', alias: 'Asha Patil', whatsappNumber: '+915550000101', messages: 'ON', visits: 1, lastVisitAt: null, nextVisitAt: null };
const HIT = { doctorId: 'd1', doctorName: 'Dr Rao', specialty: 'Orthopedics', clinicId: 'c1', clinicName: 'Riverside Hospital', clinicKind: 'HOSPITAL', addressLine: '1 Road', city: 'Pune',
  phone: '020 5550', nextFreeAt: null, matched: 'SPECIALTY' };

function renderAt(path: string) {
  const router = createMemoryRouter(routes, { initialEntries: [path] });
  render(
    <QueryClientProvider client={new QueryClient({ defaultOptions: { queries: { retry: false } } })}>
      <RouterProvider router={router} />
    </QueryClientProvider>,
  );
  return router;
}
const as = (me: Me | null) => http.get('/api/v1/me', () => (me ? HttpResponse.json(me) : HttpResponse.json({ code: 'UNAUTHENTICATED' }, { status: 401 })));

describe('Public search', () => {
  it('lets a visitor search and shows the clinic, but no booking when the patient app is off', async () => {
    const asked: string[] = [];
    server.use(as(null), http.get('/api/v1/public/config', () => HttpResponse.json({ patientApp: false, publicSearch: true })), http.get('/api/v1/public/cities', () => HttpResponse.json(['Pune'])),
      http.get('/api/v1/public/search', ({ request }) => { asked.push(new URL(request.url).searchParams.get('q')!); return HttpResponse.json({ clinics: [], doctors: [HIT] }); }));
    renderAt('/search');
    await userEvent.type(await screen.findByRole('textbox', { name: /Specialty, clinic/ }), 'bone doctor');
    await waitFor(() => expect(asked).toContain('bone doctor'));
    expect(asked.length).toBeLessThan(4); // not one request for every letter
    expect(screen.getByRole('link', { name: 'Riverside Hospital' })).toHaveAttribute('href', '/clinics/c1');
    expect(screen.getByRole('link', { name: /Call Riverside Hospital/ })).toBeInTheDocument();
    expect(screen.queryByRole('link', { name: /Book/ })).not.toBeInTheDocument();
  });

  it('is the home page of a patient, and closes without closing the patient app', async () => {
    server.use(http.get('/api/v1/appointments', () => HttpResponse.json([])));
    const home = renderAt('/');
    expect(await screen.findByRole('heading', { name: 'Find a doctor' })).toBeInTheDocument();
    expect(home.state.location.pathname).toBe('/search');
    cleanup();
    server.use(http.get('/api/v1/public/config', () => HttpResponse.json({ patientApp: true, publicSearch: false })), http.get('/api/v1/offers', () => HttpResponse.json([])));
    const router = renderAt('/search');
    expect(await screen.findByRole('heading', { name: 'My visits' })).toBeInTheDocument();
    expect(router.state.location.pathname).toBe('/visits');
  });

  it('offers booking only at the own clinic', () => {
    expect(waysToBook(ADMIN, true, HIT)?.label).toBe('Book for a patient');
    expect(waysToBook(ADMIN, true, { ...HIT, clinicId: 'other' })).toBeNull();
    expect(waysToBook({ ...ADMIN, role: 'DOCTOR' }, true, HIT)).toBeNull();
    expect(waysToBook(null, true, HIT)?.to).toBe('/register?clinicId=c1');
    expect(waysToBook(null, false, HIT)).toBeNull();
  });
});

describe('Booking for a patient', () => {
  it('asks for the length first, then books a new patient with the reason', async () => {
    const sent: Record<string, unknown> = {};
    const lengths: string[] = [];
    server.use(as(ADMIN), http.get('/api/v1/admin/patients', () => HttpResponse.json([])),
      http.get('/api/v1/slots', ({ request }) => { lengths.push(new URL(request.url).searchParams.get('minutes')!); return HttpResponse.json({ items: [{ id: 'a', startAt: '2027-06-14T09:00:00+05:30',
        endAt: '2027-06-14T10:00:00+05:30', durationMinutes: 60, doctorId: 'd1', doctorName: 'Dr Rao', specialty: 'General Medicine', location: 'Clinic A' }], nextCursor: null, serverNow: now }); }),
      http.post('/api/v1/admin/patients', async ({ request }) => { sent.patient = await request.json(); return HttpResponse.json(ASHA); }),
      http.post('/api/v1/admin/bookings', async ({ request }) => { sent.booking = await request.json(); return HttpResponse.json({ appointmentId: 'v1' }, { status: 201 }); }),
      http.get('/api/v1/admin/board', () => HttpResponse.json({ date: '2027-06-14', doctors: [], openTasks: 0, openCases: 0, reviewVacancies: 0, activeHolds: 0, serverNow: now })),
      http.get('/api/v1/admin/walkins', () => HttpResponse.json({ items: [], serverNow: now })));
    renderAt('/admin/bookings?date=2027-06-14');
    await userEvent.click(await screen.findByRole('button', { name: 'See times of Dr Rao' })); // one specialty, so it starts with the doctors
    await userEvent.click(await screen.findByRole('button', { name: '1 hour' }));
    await waitFor(() => expect(lengths.at(-1)).toBe('60'));
    await userEvent.click(await screen.findByRole('button', { name: 'Book 09:00 to 10:00 with Dr Rao' }));
    const panel = await screen.findByRole('dialog', { name: 'Monday 14 June, 09:00' });
    const book = within(panel).getByRole('button', { name: 'Book this visit' });
    await userEvent.click(within(panel).getByRole('button', { name: 'Add a new patient' }));
    await userEvent.type(within(panel).getByLabelText(/full name/), 'Asha Patil');
    await userEvent.type(within(panel).getByLabelText(/Reason for the visit/), 'Knee pain');
    expect(book).toBeDisabled(); // the number is still missing
    await userEvent.type(within(panel).getByLabelText(/WhatsApp number/), '98765 43210');
    await userEvent.click(within(panel).getByRole('checkbox'));
    await userEvent.click(book);
    await waitFor(() => expect(sent.booking).toEqual({ slotId: 'a', minutes: 60, patientId: 'p9', purpose: 'Knee pain' }));
    expect(sent.patient).toEqual({ fullName: 'Asha Patil', whatsappNumber: '98765 43210', consent: true });
    expect(await screen.findByText('Booked. Asha Patil gets a WhatsApp message.')).toBeInTheDocument();
  });
});

describe('A patient’s page', () => {
  it('shows why they came and what is still to pay', async () => {
    const visit = { id: 'v1', referenceCode: 'CR-1', status: 'COMPLETED', startAt: '2027-05-04T09:00:00+05:30', endAt: '2027-05-04T09:30:00+05:30', durationMinutes: 30, doctorId: 'd1', doctorName: 'Dr Rao',
      specialty: 'General Medicine', location: 'Clinic A', patientId: 'p9', patientAlias: 'Asha Patil', bookingChannel: 'STAFF', priorId: null, earlierEntryId: null, openCase: false, version: 1, purpose: 'Back pain', messageStatus: null };
    const bill = { id: 'b1', number: 'B-0001', patientId: 'p9', patientName: 'Asha Patil', visitId: 'v1', visitReference: 'CR-1', visitAt: visit.startAt, doctorName: 'Dr Rao', status: 'PART_PAID', total: 700, paid: 300,
      due: 400, createdAt: now, cancelReason: null, items: [{ description: 'Consultation', quantity: 1, unitPrice: 700 }], payments: [{ amount: 300, method: 'UPI', at: now }] };
    let paid: unknown;
    server.use(as(ADMIN), http.get('/api/v1/patients/p9/record', () => HttpResponse.json({ patient: ASHA, upcoming: [], history: [visit] })),
      http.get('/api/v1/admin/bills', () => HttpResponse.json([bill])), http.get('/api/v1/waitlist', () => HttpResponse.json([])),
      http.post('/api/v1/admin/bills/b1/payments', async ({ request }) => { paid = await request.json(); return HttpResponse.json({ ...bill, status: 'PAID', paid: 700, due: 0 }); }));
    renderAt('/admin/patients/p9');
    expect(await screen.findByText('Back pain')).toBeInTheDocument();
    expect(await screen.findByText('₹400.00 still to pay')).toBeInTheDocument();
    await userEvent.click(screen.getByRole('button', { name: '₹700.00' }));
    const panel = within(await screen.findByRole('dialog', { name: 'Bill B-0001' }));
    expect(panel.queryByRole('button', { name: /cancel/i })).not.toBeInTheDocument();
    await userEvent.click(panel.getByRole('button', { name: 'Record payment' }));
    await waitFor(() => expect(paid).toEqual({ amount: 400, method: 'UPI' }));
  });
});

describe('Joining CareRelay', () => {
  const form = { kind: 'CLINIC', name: 'Lakeview', registrationNumber: 'R1', addressLine: '3 Road', city: 'Pune', phone: '020', specialtyIds: ['s1'], doctors: [{ name: 'Dr Joshi', registrationNumber: 'MMC-9', specialtyId: 's1' }], adminName: 'Meera', adminEmail: 'meera@lake.example', adminWhatsapp: '+91' };
  const status = (s: string, more = {}) => http.get('/api/v1/public/clinic-requests/tok', () => HttpResponse.json({ status: s, note: null, form, specialties: ['Dermatology'], passwordSet: false, submittedAt: now, ...more }));

  it('shows the question from CareRelay above the filled-in form', async () => {
    server.use(as(null), status('NEEDS_INFO', { note: 'Please send the new number' }), http.get('/api/v1/public/specialties', () => HttpResponse.json([{ id: 's1', name: 'Dermatology' }])));
    renderAt('/clinic-request/tok');
    expect(await screen.findByText('Please send the new number')).toBeInTheDocument();
    expect(screen.getByLabelText(/Clinic name/)).toHaveValue('Lakeview');
    expect(screen.getByRole('textbox', { name: /^Doctor/ })).toHaveValue('Dr Joshi');
  });

  it('asks an approved clinic for a password', async () => {
    let chosen: unknown;
    server.use(as(null), status('APPROVED'), http.post('/api/v1/public/clinic-requests/tok/password', async ({ request }) => { chosen = await request.json(); return HttpResponse.json({ email: 'x' }); }));
    renderAt('/clinic-request/tok');
    await userEvent.type(await screen.findByLabelText(/^Password \*|^Password$/), 'good-password');
    expect(screen.getByRole('button', { name: 'Save password' })).toBeDisabled();
    await userEvent.type(screen.getByLabelText(/Password again/), 'good-password');
    await userEvent.click(screen.getByRole('button', { name: 'Save password' }));
    await waitFor(() => expect(chosen).toEqual({ password: 'good-password' }));
  });

  it('keeps clinic pages and platform pages apart', async () => {
    server.use(as({ ...ADMIN, role: 'PLATFORM_ADMIN', clinicId: null, clinicName: 'CareRelay' }), http.get('/api/v1/platform/requests', () => HttpResponse.json([])));
    const router = renderAt('/admin/patients');
    expect(await screen.findByRole('heading', { name: 'No requests to decide' })).toBeInTheDocument();
    expect(router.state.location.pathname).toBe('/platform/requests');
    expect(screen.queryByRole('link', { name: /Inbox/ })).not.toBeInTheDocument();
  });
});
