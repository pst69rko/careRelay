import { useEffect, useRef, useState } from 'react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { Alert, Box, Button, Stack, TextField, Typography } from '@mui/material';
import { api, fetchFile } from '../api/client';
import type { Visit, VisitReport } from '../api/types';
import { useAction } from '../api/useAction';
import { shortDay } from '../time/ist';
import { tokens } from '../theme';
import { FileIcon } from './art';
import { say } from './toast';
import { ConfirmPopup, ErrorNote, Loading, SidePanel, errorText } from './ui';

const MAX_BYTES = 10 * 1024 * 1024; // the server checks this too, and looks at the file itself instead of its name
const ACCEPT = 'application/pdf,image/jpeg,image/png';

/** Every report of one patient, looked up by visit. Without an id: the reports of the patient who is signed in. */
export function useReports(patientId?: string, enabled = true) {
  const list = useQuery({ queryKey: ['reports', patientId ?? 'mine'], enabled, queryFn: () => api<VisitReport[]>(`/visit-reports${patientId ? `?patientId=${patientId}` : ''}`) });
  return { error: list.error, of: (visitId: string) => list.data?.filter((r) => r.visitId === visitId) ?? [] };
}

export function ReportChips({ reports, about, canRemove }: { reports: VisitReport[]; about: string; canRemove?: boolean }) {
  const [open, setOpen] = useState<VisitReport | null>(null);
  return (
    <>
      {reports.map((r) => (
        <Box key={r.id} component="button" type="button" onClick={() => setOpen(r)} aria-label={`Open report ${r.name}`}
          sx={{ font: 'inherit', fontSize: 15, display: 'inline-flex', alignItems: 'center', gap: 1.1, minHeight: 36, px: 1.75, borderRadius: '10px', border: '1px solid #B9CAC0', bgcolor: tokens.paper,
            color: tokens.ink, cursor: 'pointer', '&:hover': { borderColor: tokens.ink }, '&:focus-visible': { outline: `2px solid ${tokens.rose}`, outlineOffset: 3 } }}>
          <FileIcon />{r.name}
        </Box>
      ))}
      {open && <ReportPanel report={open} about={about} canRemove={canRemove} onClose={() => setOpen(null)} />}
    </>
  );
}

/** A file kept in memory gets an address of its own, which ends with the panel. Nothing is written to the browser's storage. */
function useLocalAddress(file: Blob | undefined): string | null {
  const [address, setAddress] = useState<string | null>(null);
  useEffect(() => {
    if (!file) return;
    const url = URL.createObjectURL(file);
    setAddress(url);
    return () => URL.revokeObjectURL(url);
  }, [file]);
  return address;
}

function ReportPanel({ report: r, about, canRemove, onClose }: { report: VisitReport; about: string; canRemove?: boolean; onClose: () => void }) {
  const [asking, setAsking] = useState(false);
  const file = useQuery({ queryKey: ['reportFile', r.id], staleTime: Infinity, gcTime: 60_000, queryFn: () => fetchFile(`/visit-reports/${r.id}/file`) });
  const address = useLocalAddress(file.data);
  const remove = useAction({ invalidate: [['reports']], onSuccess: () => { say('Report removed.'); onClose(); } });
  const image = r.contentType.startsWith('image/');
  return (
    <SidePanel title={r.name} onClose={onClose} width={640}>
      <Typography color="textSecondary" sx={{ mt: 1 }}>{about}, added {shortDay(r.addedAt)}</Typography>
      <ErrorNote error={file.error} onRetry={() => file.refetch()} />
      {file.isLoading && <Loading label="Opening the report" />}
      {address && <>
        <Box sx={{ mt: 3, border: `1px solid ${tokens.line}`, borderRadius: '12px', overflow: 'hidden', bgcolor: '#fff', flex: image ? 'none' : '1 1 480px', minHeight: image ? 0 : 420, display: 'flex' }}>
          {image ? <Box component="img" src={address} alt={r.name} sx={{ width: '100%', display: 'block' }} />
            : <Box component="iframe" src={address} title={r.name} sx={{ border: 0, width: '100%', minHeight: 420 }} />}
        </Box>
        <Stack direction="row" sx={{ mt: 3, gap: 3, alignItems: 'center', flex: 'none' }}>
          <Button variant="outlined" component="a" href={address} download={`${r.name}.${r.contentType === 'application/pdf' ? 'pdf' : r.contentType === 'image/png' ? 'png' : 'jpg'}`}>Download</Button>
          {canRemove && <Button variant="text" color="error" onClick={() => setAsking(true)}>Remove this report</Button>}
        </Stack>
      </>}
      {asking && (
        <ConfirmPopup title="Remove this report?" confirmLabel="Remove it" keepLabel="Keep it" busy={remove.isPending} onClose={() => setAsking(false)}
          onConfirm={() => remove.mutate({ path: `/admin/visit-reports/${r.id}`, method: 'DELETE' })}>
          <Typography color="textSecondary">The file is deleted and cannot be brought back.</Typography>
          <ErrorNote error={remove.error} />
        </ConfirmPopup>
      )}
    </SidePanel>
  );
}

/** The administrator puts a paper, a photo or a PDF with the visit it belongs to. */
export function AddReportPanel({ visit, about, onClose }: { visit: Visit; about: string; onClose: () => void }) {
  const qc = useQueryClient();
  const input = useRef<HTMLInputElement>(null);
  const [name, setName] = useState('');
  const [file, setFile] = useState<File | null>(null);
  const tooLarge = !!file && file.size > MAX_BYTES;
  const add = useMutation({
    mutationFn: () => {
      const body = new FormData();
      body.set('name', name.trim());
      body.set('file', file!);
      return api<VisitReport>(`/admin/visits/${visit.id}/reports`, { method: 'POST', body });
    },
    onSuccess: () => { qc.invalidateQueries({ queryKey: ['reports'] }); say('Report added.'); onClose(); },
  });
  const take = (f: File | undefined) => {
    if (!f) return;
    setFile(f);
    if (!name.trim()) setName(f.name.replace(/\.[^.]+$/, ''));
  };
  return (
    <SidePanel title="Add a report" onClose={onClose}>
      <Typography color="textSecondary" sx={{ mt: 1, mb: 3.5 }}>{about}</Typography>
      <Stack component="form" sx={{ gap: 3 }} onSubmit={(e) => { e.preventDefault(); add.mutate(); }}>
        <TextField label="What is it" required value={name} onChange={(e) => setName(e.target.value)} placeholder="For example X-ray, blood test"
          slotProps={{ htmlInput: { maxLength: 120 }, inputLabel: { shrink: true } }} />
        <input ref={input} type="file" accept={ACCEPT} hidden aria-label="Report file" onChange={(e) => take(e.target.files?.[0])} />
        <Box component="button" type="button" onClick={() => input.current?.click()} onDragOver={(e: React.DragEvent) => e.preventDefault()}
          onDrop={(e: React.DragEvent) => { e.preventDefault(); take(e.dataTransfer.files[0]); }}
          sx={{ font: 'inherit', minHeight: 120, border: '1px dashed #6B8176', borderRadius: '20px', background: 'none', color: tokens.ink, cursor: 'pointer', overflowWrap: 'anywhere', px: 2,
            '&:hover': { bgcolor: tokens.celadon2 }, '&:focus-visible': { outline: `2px solid ${tokens.rose}`, outlineOffset: 3 } }}>
          {file ? `${file.name}, choose another` : 'Choose a PDF or a photo'}
        </Box>
        {tooLarge && <Alert severity="error">This file is larger than 10 MB. Choose a smaller one.</Alert>}
        {add.isError && <Alert severity="error">{errorText(add.error)}</Alert>}
        <Button type="submit" variant="contained" disabled={!name.trim() || !file || tooLarge || add.isPending}>{add.isPending ? 'Adding' : 'Add report'}</Button>
      </Stack>
    </SidePanel>
  );
}
