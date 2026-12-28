import Cookies from 'js-cookie'

const TokenKey = 'lingshu_oa_client_token'
const RefreshTokenKey = 'lingshu_oa_client_refresh_token'
const EntryKey = 'lingshu_oa_client_entry'

function cookieOptions() {
  return {
    sameSite: 'Lax' as const,
    secure: window.location.protocol === 'https:',
  }
}

export function getEntryId(): string | undefined {
  return Cookies.get(EntryKey)
}

export function setEntryId(entryId: string): void {
  Cookies.set(EntryKey, entryId, cookieOptions())
}

export function getToken(): string | undefined {
  return Cookies.get(TokenKey)
}

export function setToken(token: string): void {
  Cookies.set(TokenKey, token, cookieOptions())
}

export function getRefreshToken(): string | undefined {
  return Cookies.get(RefreshTokenKey)
}

export function setRefreshToken(token: string): void {
  Cookies.set(RefreshTokenKey, token, cookieOptions())
}

export function removeRefreshToken(): void {
  return Cookies.remove(RefreshTokenKey, cookieOptions())
}

export function removeToken(): void {
  Cookies.remove(TokenKey, cookieOptions())
  Cookies.remove(EntryKey, cookieOptions())
  return removeRefreshToken()
}
