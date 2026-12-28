import { describe, expect, it } from 'vitest';
import { render, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { http, HttpResponse } from 'msw';
import { createMemoryRouter, RouterProvider } from 'react-router';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { routes } from '../App';
import { DOCTORS, ME, server } from '../test/server';

const now = '2027-06-10T10:00:00+05:30';
const ADMIN = { ...ME, role: 'ADMIN', login: 'reception', clinicCity: 'Pune', profile: { displayName: 'Anita Desai' } };
const asAdmin = http.get('/api/v1/me', () => HttpResponse.json(ADMIN));

function renderAt(path: string) {
  const router = createMemoryRouter(routes, { initialEntries: [path] });
  render(
    <QueryClientProvider client={new QueryClient({ defaultOptions: { queries: { retry: false } } })}>
      <RouterProvider router={router} />
    </QueryClientProvider>,
  );
  return router;
}

describe('A cancelled time', () => {
  it('stays cancelled until the person who was asked says yes', async () => {
    let state: 'BOOKED' | 'CANCELLED' | 'ASKED' | 'TAKEN' = 'BOOKED';
    const sent: Record<string, unknown> = {};
    const ganesh = { entryId: 'w1', patientId: 'p2', name: 'Ganesh More', whatsappNumber: '+915550000128', purpose: 'Fever', localWindows: [], joinedAt: now, standing: 'READY' };
    const visit = () => ({ id: state === 'TAKEN' ? 'v2' : 'v1', patientId: state === 'TAKEN' ? 'p2' : 'p1', patientAlias: state === 'TAKEN' ? 'Ganesh More' : 'Vikram Shah',
      status: state === 'BOOKED' || state === 'TAKEN' ? 'BOOKED' : 'CANCELLED_PATIENT', version: 3, referenceCode: 'CR-1', bookingChannel: 'STAFF', purpose: 'Check-up' });
    const item = () => ({ slotId: 's11', startAt: '2027-06-10T11:00:00+05:30', endAt: '2027-06-10T11:30:00+05:30', slotStatus: state === 'BOOKED' || state === 'TAKEN' ? 'BOOKED' : 'RECOVERY', visit: visit(),
      reservation: state === 'ASKED' ? { id: 'r1', kind: 'OFFER', patientAlias: 'Ganesh More', expiresAt: '2027-06-10T11:00:00+05:30' } : null,
      vacancy: state === 'CANCELLED' || state === 'ASKED' ? { id: 'vac', status: 'RECOVERY' } : null, flags: [] });
    server.use(asAdmin,
      http.get('/api/v1/admin/board', () => HttpResponse.json({ date: '2027-06-10', doctors: [{ doctorId: 'd1', doctorName: 'Dr Rao', specialty: 'General Medicine', items: [item()] }], openTasks: 0, openCases: 0,
        reviewVacancies: 0, activeHolds: 0, serverNow: now })),
      http.get('/api/v1/waitlist', () => HttpResponse.json([{ id: 'w1', type: 'NEW', status: 'ACTIVE', doctorId: 'd1', doctorName: 'Dr Rao', patientId: 'p2', patientAlias: 'Ganesh More', from: '2027-06-10', to: '2027-07-08',
        localWindows: [], joinedAt: now, whatsappNumber: '+915550000128', purpose: 'Fever' }])),
      http.get('/api/v1/patients/:id/record', ({ params }) => HttpResponse.json({ patient: { id: params.id, alias: 'x', whatsappNumber: '+91', messages: 'ON' }, upcoming: [], history: [] })),
      http.post('/api/v1/appointments/v1/cancel', async ({ request }) => { sent.cancel = await request.json(); state = 'CANCELLED'; return HttpResponse.json({ appointmentId: 'v1', status: 'CANCELLED_PATIENT', vacancyId: 'vac', late: false }); }),
      http.get('/api/v1/admin/vacancies/vac/candidates', () => HttpResponse.json({ vacancyId: 'vac', status: 'RECOVERY', open: true, candidates: [ganesh],
        asked: state === 'ASKED' ? { offerId: 'o1', patientId: 'p2', name: 'Ganesh More', channel: 'WHATSAPP', askedAt: now, expiresAt: '2027-06-10T11:00:00+05:30' } : null })),
      http.post('/api/v1/admin/vacancies/vac/ask', async ({ request }) => { sent.ask = await request.json(); state = 'ASKED'; return HttpResponse.json({ offerId: 'o1' }); }),
      http.get('/api/v1/admin/whatsapp/chats/p2', () => HttpResponse.json(state === 'ASKED' ? [{ id: 'm1', fromClinic: true, text: 'Can you come?', at: now, status: 'DELIVERED', buttons: ['ACCEPT', 'DECLINE'], answered: null }] : [])),
      http.post('/api/v1/admin/whatsapp/chats/p2/tap', async ({ request }) => { sent.tap = await request.json(); state = 'TAKEN'; return HttpResponse.json({}); }));
    renderAt('/admin/board');

    await userEvent.click(await screen.findByRole('button', { name: /^11:00 to 11:30 Dr Rao, Vikram Shah, Scheduled/ }));
    const panel = await screen.findByRole('dialog', { name: '11:00 to 11:30' });
    await userEvent.click(within(panel).getByRole('button', { name: 'Cancel appointment' }));
    await userEvent.click(within(panel).getByRole('button', { name: 'Cancel appointment' }));
    await waitFor(() => expect(sent.cancel).toEqual({ reasonCode: 'PATIENT_OTHER', version: 3 }));

    await userEvent.click(await within(panel).findByRole('button', { name: 'Ask Ganesh on WhatsApp' }));
    expect(sent.ask).toEqual({ waitEntryId: 'w1' });
    expect(await within(panel).findByText('Waiting for Ganesh to answer')).toBeInTheDocument();
    expect(within(panel).getByText('Cancelled')).toBeInTheDocument(); // asking schedules nobody

    const yes = await within(panel).findByRole('button', { name: 'Yes, I can come' });
    await waitFor(() => expect(yes).toBeEnabled());
    await userEvent.click(yes);
    expect(sent.tap).toEqual({ messageId: 'm1', button: 'ACCEPT' });
    expect(await within(panel).findByText('Ganesh More')).toBeInTheDocument();
    expect(await within(panel).findByText('Scheduled')).toBeInTheDocument();
  });
});

describe('Registering a hospital', () => {
  it('needs two specialties and one for every doctor before it can be sent', async () => {
    let sent: { kind: string; specialtyIds: string[]; doctors: unknown[] } | undefined;
    server.use(http.get('/api/v1/me', () => HttpResponse.json({ code: 'UNAUTHENTICATED' }, { status: 401 })),
      http.get('/api/v1/public/specialties', () => HttpResponse.json([{ id: 's1', name: 'Cardiology' }, { id: 's2', name: 'Pediatrics' }])),
      http.post('/api/v1/public/clinic-requests', async ({ request }) => { sent = await request.json() as typeof sent; return HttpResponse.json({ token: 'tok' }, { status: 201 }); }),
      http.get('/api/v1/public/clinic-requests/tok', () => HttpResponse.json({}, { status: 404 })));
    renderAt('/register-clinic');
    const send = await screen.findByRole('button', { name: 'Send request' });
    await userEvent.click(screen.getByRole('button', { name: 'Multi-specialty hospital' }));
    await userEvent.click(await screen.findByRole('button', { name: 'Cardiology' }));
    expect(screen.getByText('Choose at least two specialties first.')).toBeInTheDocument();
    await userEvent.click(screen.getByRole('button', { name: 'Pediatrics' }));
    expect(send).toBeDisabled();
    const doctor = screen.getByRole('group', { name: 'Doctor 1' });
    await userEvent.type(within(doctor).getByLabelText(/^Doctor/), 'Dr Sen');
    await userEvent.type(within(doctor).getByLabelText(/Registration number/), 'MMC-2');
    await userEvent.click(within(doctor).getByRole('combobox', { name: /Specialty/ }));
    await userEvent.click(await screen.findByRole('option', { name: 'Pediatrics' }));
    expect(send).toBeEnabled();
    for (const [label, text] of [[/Hospital name/, 'Lotus'], [/^Address/, '5 Road'], [/^City/, 'Pune'], [/Phone for patients/, '020 555'], [/Full name \*|^Full name/, 'Tara'], [/Email to sign in/, 'tara@lotus.example'], [/WhatsApp number/, '98765 43210']] as const) {
      await userEvent.type(screen.getByLabelText(label), text);
    }
    await userEvent.type(screen.getAllByLabelText(/Registration number/)[0], 'MH-1');
    await userEvent.click(send);
    await waitFor(() => expect(sent).toMatchObject({ kind: 'MULTI_SPECIALTY', specialtyIds: ['s1', 's2'], doctors: [{ name: 'Dr Sen', registrationNumber: 'MMC-2', specialtyId: 's2' }] }));
  }, 15_000);
});

describe('The administrator', () => {
  it('starts on the home page and finds the doctors under their specialties', async () => {
    server.use(asAdmin, http.get('/api/v1/doctors', () => HttpResponse.json([...DOCTORS, { ...DOCTORS[0], id: 'd2', displayName: 'Dr Bose', specialtyId: 's2', specialty: 'Orthopedics' }])),
      http.get('/api/v1/admin/cases', () => HttpResponse.json([])), http.get('/api/v1/admin/tasks', () => HttpResponse.json([])),
      http.get('/api/v1/admin/board', () => HttpResponse.json({ date: '2027-06-10', doctors: [], openTasks: 0, openCases: 0, reviewVacancies: 0, activeHolds: 0, serverNow: now })));
    const router = renderAt('/');
    expect(await screen.findByRole('heading', { name: /Good .*Anita/ })).toBeInTheDocument();
    expect(router.state.location.pathname).toBe('/admin/home');
    await userEvent.click(screen.getByRole('link', { name: 'Bookings' }));
    await userEvent.click(await screen.findByRole('button', { name: /Orthopedics/ }));
    expect(await screen.findByRole('heading', { name: 'Dr Bose' })).toBeInTheDocument();
    expect(screen.queryByText('Dr Rao')).not.toBeInTheDocument();
  });

  it('sees the reports of each past visit and can add one', async () => {
    const visit = { id: 'v1', referenceCode: 'CR-1', status: 'COMPLETED', startAt: '2027-05-04T09:00:00+05:30', endAt: '2027-05-04T09:30:00+05:30', durationMinutes: 30, doctorId: 'd1', doctorName: 'Dr Rao', specialty: null,
      location: 'Clinic A', patientId: 'p9', patientAlias: 'Asha Patil', openCase: false, version: 1, purpose: 'Back pain' };
    server.use(asAdmin, http.get('/api/v1/patients/p9/record', () => HttpResponse.json({ patient: { id: 'p9', alias: 'Asha Patil', whatsappNumber: null, messages: 'OFF' }, upcoming: [],
      history: [visit, { ...visit, id: 'v0', referenceCode: 'CR-0', purpose: 'Fever' }] })),
      http.get('/api/v1/admin/bills', () => HttpResponse.json([])),
      http.get('/api/v1/visit-reports', () => HttpResponse.json([{ id: 'r1', visitId: 'v0', name: 'Blood test', contentType: 'application/pdf', sizeBytes: 4, addedAt: now }])));
    renderAt('/admin/patients/p9');
    const [back, fever] = (await screen.findAllByRole('button', { name: 'Add a report' })).map((b) => b.parentElement!);
    expect(await within(fever).findByRole('button', { name: 'Open report Blood test' })).toBeInTheDocument();
    expect(within(back).queryByRole('button', { name: /Open report/ })).not.toBeInTheDocument();
    await userEvent.click(within(back).getByRole('button', { name: 'Add a report' }));
    const panel = await screen.findByRole('dialog', { name: 'Add a report' });
    await userEvent.upload(within(panel).getByLabelText('Report file'), new File(['%PDF'], 'X-ray.pdf', { type: 'application/pdf' }));
    expect(within(panel).getByLabelText(/What is it/)).toHaveValue('X-ray'); // named after the file until someone types
    // the upload itself is covered by T17 and the browser walkthrough: Vitest cannot send a jsdom file
    expect(within(panel).getByRole('button', { name: 'Add report' })).toBeEnabled();
  });
});
