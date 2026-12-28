import { useQuery } from '@tanstack/react-query';
import { api } from './client';

/**
 * What this installation has switched on: whether patients can sign in and book themselves, and, separately, whether
 * the doctor search is open. Undefined until the answer is here.
 */
export function useConfig() {
  return useQuery({ queryKey: ['config'], queryFn: () => api<{ patientApp: boolean; publicSearch: boolean }>('/public/config'), staleTime: Infinity }).data;
}
