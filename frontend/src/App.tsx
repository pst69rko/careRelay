import { createBrowserRouter, Navigate } from 'react-router';
import { Layout } from './components/Layout';
import { RequireRole } from './auth/RequireRole';
import { Login } from './routes/Login';
import { Register } from './routes/Register';
import { Find } from './routes/Find';
import { DoctorSchedule } from './routes/DoctorSchedule';
import { NotFound } from './routes/NotFound';
import { HoldReview } from './routes/patient/HoldReview';
import { Visits } from './routes/patient/Visits';
import { VisitDetail } from './routes/patient/VisitDetail';
import { Waitlist, WaitlistNew } from './routes/patient/Waitlist';
import { Inbox } from './routes/patient/Inbox';
import { OfferPage } from './routes/patient/OfferPage';
import { ProposalPage } from './routes/patient/ProposalPage';
import { DoctorToday } from './routes/doctor/DoctorToday';
import { BlockTime } from './routes/doctor/BlockTime';
import { Board } from './routes/admin/Board';
import { Bookings } from './routes/admin/Bookings';
import { AdminHome } from './routes/admin/AdminHome';
import { Tasks } from './routes/admin/Tasks';
import { Cases } from './routes/admin/Cases';
import { Reports } from './routes/admin/Reports';
import { Ops } from './routes/admin/Ops';
import { WalkIns } from './routes/admin/WalkIns';
import { Experiments } from './routes/admin/Experiments';
import { Patients } from './routes/admin/Patients';
import { PatientPage } from './routes/admin/PatientPage';
import { WhatsApp } from './routes/admin/WhatsApp';
import { ClinicPage, Search } from './routes/public/Search';
import { ClinicRequestPage, RegisterClinic } from './routes/public/RegisterClinic';
import { Requests } from './routes/platform/Requests';
import { Clinics } from './routes/platform/Clinics';
import { ClinicSetup } from './routes/admin/ClinicSetup';
import { useMe, homeFor } from './auth/useMe';

function Home() {
  const { data: me, isLoading } = useMe();
  if (isLoading) return null;
  return <Navigate to={me ? homeFor(me.role) : '/login'} replace />;
}

export const routes = [
  { path: '/login', element: <Login /> },
  { path: '/register', element: <Register /> },
  { path: '/search', element: <Search /> },
  { path: '/clinics/:id', element: <ClinicPage /> },
  { path: '/register-clinic', element: <RegisterClinic /> },
  { path: '/clinic-request/:token', element: <ClinicRequestPage /> },
  // an offer has the screen to itself: no menu, only the time and the answer
  { element: <RequireRole roles={['PATIENT', 'ADMIN']} />, children: [{ path: '/inbox/offers/:offerId', element: <OfferPage /> }] },
  {
    element: <Layout />,
    children: [
      {
        element: <RequireRole roles={['PATIENT', 'ADMIN']} />,
        children: [
          { path: '/find', element: <Find />, children: [{ path: 'hold/:holdId', element: <HoldReview /> }] },
          { path: '/visits/:id', element: <VisitDetail /> },
          { path: '/waitlist/new', element: <WaitlistNew /> },
        ],
      },
      {
        element: <RequireRole roles={['PATIENT']} />,
        children: [
          { path: '/visits', element: <Visits /> },
          { path: '/waitlist', element: <Waitlist /> },
          { path: '/inbox/proposals/:id', element: <ProposalPage /> },
        ],
      },
      { element: <RequireRole roles={['PATIENT', 'ADMIN', 'DOCTOR']} />, children: [{ path: '/inbox', element: <Inbox /> }] },
      {
        element: <RequireRole roles={['DOCTOR']} />,
        children: [
          { path: '/doctor/today', element: <DoctorToday /> },
          { path: '/doctor/schedule', element: <DoctorSchedule /> },
          { path: '/doctor/block', element: <BlockTime /> },
        ],
      },
      {
        element: <RequireRole roles={['ADMIN']} />,
        children: [
          { path: '/admin/home', element: <AdminHome /> },
          { path: '/admin/board', element: <Board /> },
          { path: '/admin/bookings', element: <Bookings /> },
          { path: '/admin/patients', element: <Patients /> },
          { path: '/admin/patients/:id', element: <PatientPage /> },
          { path: '/admin/whatsapp', element: <WhatsApp /> },
          { path: '/admin/whatsapp/:patientId', element: <WhatsApp /> },
          { path: '/admin/tasks', element: <Tasks /> },
          { path: '/admin/cases', element: <Cases /> },
          { path: '/admin/hours', element: <BlockTime /> },
          // addresses of earlier versions, still in old messages and bookmarks
          { path: '/admin/vacancies', element: <Navigate to="/admin/board" replace /> },
          { path: '/admin/absences', element: <Navigate to="/admin/hours" replace /> },
          { path: '/admin/schedules', element: <Navigate to="/admin/bookings" replace /> },
          { path: '/admin/walkins', element: <WalkIns /> },
          { path: '/admin/reports', element: <Reports /> },
          { path: '/admin/experiments', element: <Experiments /> },
          { path: '/admin/ops', element: <Ops /> },
          { path: '/admin/clinic', element: <ClinicSetup /> },
        ],
      },
      {
        element: <RequireRole roles={['PLATFORM_ADMIN']} />,
        children: [{ path: '/platform/requests', element: <Requests /> }, { path: '/platform/clinics', element: <Clinics /> }],
      },
      { path: '/', element: <Home /> },
      { path: '*', element: <NotFound /> },
    ],
  },
];

export const router = () => createBrowserRouter(routes);
