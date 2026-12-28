import { useQuery } from '@tanstack/react-query';
import { Box, Typography } from '@mui/material';
import { api } from '../../api/client';
import type { PatientRecord } from '../../api/types';
import { ReportChips, useReports } from '../../components/Reports';
import { ErrorNote, Loading, Row, Rows, SidePanel } from '../../components/ui';
import { shortDay, shortWhen } from '../../time/ist';
import { visitWord } from '../../words';

/** What this patient came to this doctor for before. With the reports of those visits. Bills and other doctors' visits are not shown. */
export function PatientHistory({ patientId, name, onClose }: { patientId: string; name: string; onClose: () => void }) {
  const record = useQuery({ queryKey: ['record', patientId], queryFn: () => api<PatientRecord>(`/patients/${patientId}/record`) });
  const reports = useReports(patientId);
  const visits = record.data ? [...record.data.upcoming].reverse().concat(record.data.history) : [];
  return (
    <SidePanel title={name} onClose={onClose}>
      <Typography color="textSecondary" sx={{ mt: 1, mb: 3 }}>Visits with you</Typography>
      {record.isLoading && <Loading />}
      <ErrorNote error={record.error} />
      {record.data && (
        <Rows label="Visits with you">
          {visits.map((v) => (
            <Row key={v.id} sx={{ py: 2 }}>
              <Box>
                <Typography sx={{ fontSize: 18 }}>{v.purpose ?? 'No reason noted'}</Typography>
                <Typography color="textSecondary">{shortWhen(v.startAt)}, {visitWord(v.status)[0].toLowerCase()}</Typography>
                <Box sx={{ display: 'flex', flexWrap: 'wrap', gap: 1, mt: 1, '&:empty': { display: 'none' } }}>
                  <ReportChips reports={reports.of(v.id)} about={`${shortDay(v.startAt)}, ${v.doctorName}`} />
                </Box>
              </Box>
            </Row>
          ))}
        </Rows>
      )}
    </SidePanel>
  );
}
