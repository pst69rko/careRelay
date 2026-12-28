import { useQuery } from '@tanstack/react-query';
import { api, ApiError } from '../api/client';
import type { Me, Role } from '../api/types';

/** The signed-in user, or null when there is no session. Route guards use it; the API stays the real control. */
export function useMe() {
  return useQuery<Me | null>({
    queryKey: ['me'],
    queryFn: async () => {
      try {
        return await api<Me>('/me');
      } catch (e) {
        if (e instanceof ApiError && e.status === 401) return null;
        throw e;
      }
    },
    staleTime: 60_000,
  });
}

export function homeFor(role: Role): string {
  return role === 'PLATFORM_ADMIN' ? '/platform/requests' : role === 'DOCTOR' ? '/doctor/today' : role === 'ADMIN' ? '/admin/board' : '/visits';
}
