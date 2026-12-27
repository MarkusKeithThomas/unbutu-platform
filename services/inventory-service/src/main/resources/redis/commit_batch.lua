-- Như commit.lua nhưng cho NHIỀU đơn của cùng 1 sự kiện trong 1 lượt gọi (booking chốt vé theo lô). Từng đơn độc lập:
-- 1 đơn không còn đủ vé không ảnh hưởng đơn khác.
-- KEYS: 1 avail 2 holds 3.. hold của từng đơn   ARGV: với mỗi đơn: reservationId, số cặp n, rồi n cặp ticketTypeId, qty
-- Trả về: với mỗi đơn 2 phần tử: FROM_HOLD | LATE | SOLD_OUT, và hạng vé thiếu (hoặc '')
local out, a = {}, 1
for k = 3, #KEYS do
  local id, last = ARGV[a], a + 1 + 2 * tonumber(ARGV[a + 1])
  local outcome, short = 'FROM_HOLD', ''
  redis.call('ZREM', KEYS[2], id)
  if redis.call('DEL', KEYS[k]) == 0 then                 -- hold đã mất (trả muộn / Redis mất dữ liệu) → lấy lại từ số còn
    for i = a + 2, last, 2 do
      if tonumber(redis.call('HGET', KEYS[1], ARGV[i]) or '0') < tonumber(ARGV[i + 1]) then
        short = ARGV[i]
        break
      end
    end
    if short ~= '' then
      outcome = 'SOLD_OUT'
    else
      outcome = 'LATE'
      for i = a + 2, last, 2 do
        redis.call('HINCRBY', KEYS[1], ARGV[i], -tonumber(ARGV[i + 1]))
      end
    end
  end
  out[#out + 1] = outcome
  out[#out + 1] = short
  a = last + 1
end
return out
