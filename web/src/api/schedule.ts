import request from '@/request/request'
import {
  bookingCancelRequest,
  bookingCreateRequest,
  bookingForceCancelRequest,
  bookingLedgerGetRequest,
  bookingResubmitRequest,
  myBookingsRequest,
  roomEnabledRequest,
  roomListRequest,
  roomRemoveRequest,
  roomSaveRequest,
  roomStatusRequest,
  roomUpdateRequest,
  timelineRequest,
} from '@/config/schedule'
import type { ApiResponse, EntityId } from '@/types/domain'
import type {
  BookingRecord,
  BookingSaveForm,
  DayTimelineRecord,
  MeetingRoomForm,
  MeetingRoomRecord,
} from '@/config/schedule'

/** 会议室与预约的 HTTP 薄包装（#389）：形状与校验都在 `config/schedule`。 */

export function listRooms(): Promise<ApiResponse<MeetingRoomRecord[]>> {
  return request<MeetingRoomRecord[]>(roomListRequest())
}

export function listEnabledRooms(): Promise<ApiResponse<MeetingRoomRecord[]>> {
  return request<MeetingRoomRecord[]>(roomEnabledRequest())
}

export function saveRoom(form: MeetingRoomForm): Promise<ApiResponse<MeetingRoomRecord>> {
  return request<MeetingRoomRecord>(roomSaveRequest(form))
}

export function updateRoom(form: MeetingRoomForm): Promise<ApiResponse<MeetingRoomRecord>> {
  return request<MeetingRoomRecord>(roomUpdateRequest(form))
}

export function changeRoomStatus(
  id: EntityId,
  status: number,
): Promise<ApiResponse<MeetingRoomRecord>> {
  return request<MeetingRoomRecord>(roomStatusRequest(id, status))
}

export function removeRoom(id: EntityId): Promise<ApiResponse<null>> {
  return request<null>(roomRemoveRequest(id))
}

export function loadTimeline(date: string): Promise<ApiResponse<DayTimelineRecord>> {
  return request<DayTimelineRecord>(timelineRequest(date))
}

export function listMyBookings(): Promise<ApiResponse<BookingRecord[]>> {
  return request<BookingRecord[]>(myBookingsRequest())
}

export function createBooking(form: BookingSaveForm): Promise<ApiResponse<BookingRecord>> {
  return request<BookingRecord>(bookingCreateRequest(form))
}

export function resubmitBooking(
  id: EntityId,
  form: BookingSaveForm,
  idempotencyKey: string,
): Promise<ApiResponse<BookingRecord>> {
  return request<BookingRecord>(bookingResubmitRequest(id, form, idempotencyKey))
}

export function cancelBooking(id: EntityId): Promise<ApiResponse<BookingRecord>> {
  return request<BookingRecord>(bookingCancelRequest(id))
}

export function getLedgerBooking(id: EntityId): Promise<ApiResponse<BookingRecord>> {
  return request<BookingRecord>(bookingLedgerGetRequest(id))
}

export function forceCancelBooking(
  id: EntityId,
  reason: string,
): Promise<ApiResponse<BookingRecord>> {
  return request<BookingRecord>(bookingForceCancelRequest(id, reason))
}
