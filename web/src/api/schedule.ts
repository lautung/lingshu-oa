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
  workRoomOptionsRequest,
} from '@/config/schedule'
import type { ApiResponse, EntityId } from '@/types/domain'
import {
  eventCancelRequest,
  eventCreateRequest,
  eventGetRequest,
  eventMinutesRequest,
  eventRespondRequest,
  eventUpdateRequest,
  colleaguesRequest,
  freeBusyRequest,
  myEventsRequest,
  todayScheduleRequest,
} from '@/config/schedule'
import type {
  BookingRecord,
  EventForm,
  EventQuery,
  EventRecord,
  FreeBusyRecord,
  ScheduleUserRefRecord,
  TodayScheduleRecord,
  BookingSaveForm,
  DayTimelineRecord,
  MeetingRoomForm,
  MeetingRoomRecord,
} from '@/config/schedule'

/** 会议室、预约与日程的 HTTP 薄包装（#389/#390）：形状与校验都在 `config/schedule`。 */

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

export function listWorkRooms(): Promise<ApiResponse<MeetingRoomRecord[]>> {
  return request<MeetingRoomRecord[]>(workRoomOptionsRequest())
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

// ---------------------------------------------------------------------------
// 日程（#390）
// ---------------------------------------------------------------------------

export function listMyEvents(query: EventQuery = {}): Promise<ApiResponse<EventRecord[]>> {
  return request<EventRecord[]>(myEventsRequest(query))
}

export function getEvent(id: EntityId): Promise<ApiResponse<EventRecord>> {
  return request<EventRecord>(eventGetRequest(id))
}

export function createEvent(
  form: EventForm,
  clientRequestId: string,
): Promise<ApiResponse<EventRecord>> {
  return request<EventRecord>(eventCreateRequest(form, clientRequestId))
}

export function updateEvent(
  form: EventForm,
  clientRequestId: string,
): Promise<ApiResponse<EventRecord>> {
  return request<EventRecord>(eventUpdateRequest(form, clientRequestId))
}

export function cancelEvent(id: EntityId): Promise<ApiResponse<null>> {
  return request<null>(eventCancelRequest(id))
}

export function respondEvent(
  id: EntityId,
  responseStatus: number,
): Promise<ApiResponse<EventRecord>> {
  return request<EventRecord>(eventRespondRequest(id, responseStatus))
}

export function saveEventMinutes(
  id: EntityId,
  summary: string,
  minutesDocId?: EntityId | null,
): Promise<ApiResponse<EventRecord>> {
  return request<EventRecord>(eventMinutesRequest(id, summary, minutesDocId))
}

export function loadFreeBusy(userId: EntityId, date: string): Promise<ApiResponse<FreeBusyRecord>> {
  return request<FreeBusyRecord>(freeBusyRequest(userId, date))
}

export function loadColleagues(): Promise<ApiResponse<ScheduleUserRefRecord[]>> {
  return request<ScheduleUserRefRecord[]>(colleaguesRequest())
}

export function loadTodaySchedule(): Promise<ApiResponse<TodayScheduleRecord>> {
  return request<TodayScheduleRecord>(todayScheduleRequest())
}
