(ns lifestream.dates-test
  (:require [clojure.test :refer [deftest is testing]]
            [lifestream.dates :as dates]))

(deftest parse-and-format-date-test
  (testing "valid dates round-trip"
    (is (= {:year 2026 :month 12 :day 1} (dates/parse-date "2026-12-01")))
    (is (= "2026-12-01" (dates/format-date {:year 2026 :month 12 :day 1})))
    (is (true? (dates/valid-date? "2024-02-29")))
    (is (false? (dates/valid-date? "2026-02-29")))
    (is (false? (dates/valid-date? "2026-13-01")))
    (is (false? (dates/valid-date? "not-a-date")))))

(deftest date-arithmetic-test
  (testing "epoch, leap years, year boundaries, and diff-days"
    (is (= 0 (dates/iso->days "1970-01-01")))
    (is (= "1970-01-01" (dates/days->iso 0)))
    (is (= "2024-03-01" (dates/add-days "2024-02-28" 2)))
    (is (= "2025-03-01" (dates/add-days "2025-02-28" 1)))
    (is (= "2027-01-01" (dates/add-days "2026-12-31" 1)))
    (is (= "2025-12-31" (dates/add-days "2026-01-01" -1)))
    (is (= 31 (dates/diff-days "2026-12-01" "2027-01-01")))
    (is (= -1 (dates/diff-days "2026-12-01" "2026-11-30")))))

(deftest weekday-and-formatting-test
  (testing "weekdays and month headers"
    (is (= "THU" (dates/weekday-short-name "1970-01-01")))
    (is (= "TUE" (dates/weekday-short-name "2026-12-01")))
    (is (= "Tuesday" (dates/weekday-long-name "2026-12-01")))
    (is (= "December 2026" (dates/format-month-year "2026-12-01")))
    (is (= "2026-12" (dates/month-year-key "2026-12-01"))))

  (testing "12-hour time formatting"
    (is (= "12:00 AM" (dates/format-time-12h "00:00")))
    (is (= "9:05 AM" (dates/format-time-12h "09:05")))
    (is (= "12:30 PM" (dates/format-time-12h "12:30")))
    (is (= "5:45 PM" (dates/format-time-12h "17:45")))
    (is (= "" (dates/format-time-12h "")))))

(deftest date-range-test
  (is (= ["2026-11-30" "2026-12-01" "2026-12-02"]
         (dates/date-range "2026-11-30" "2026-12-02")))
  (is (= [] (dates/date-range "2026-12-05" "2026-12-01"))))

(deftest recurrence-matching-test
  (testing "daily, weekdays, weekly, monthly, and yearly recurrence rules"
    (is (true? (dates/recurrence-matches? "2026-12-01" "daily" "2026-12-01")))
    (is (true? (dates/recurrence-matches? "2026-12-01" "daily" "2026-12-05")))
    (is (false? (dates/recurrence-matches? "2026-12-01" "daily" "2026-11-30")))

    ;; 2026-12-05 is Saturday, 2026-12-06 is Sunday, 2026-12-07 is Monday
    (is (false? (dates/recurrence-matches? "2026-12-01" "weekdays" "2026-12-05")))
    (is (false? (dates/recurrence-matches? "2026-12-01" "weekdays" "2026-12-06")))
    (is (true? (dates/recurrence-matches? "2026-12-01" "weekdays" "2026-12-07")))

    ;; Weekly matches same day of week (Tuesday)
    (is (true? (dates/recurrence-matches? "2026-12-01" "weekly" "2026-12-08")))
    (is (false? (dates/recurrence-matches? "2026-12-01" "weekly" "2026-12-09")))

    ;; Monthly clamps 31st to Feb 28 in non-leap year
    (is (true? (dates/recurrence-matches? "2026-01-31" "monthly" "2026-02-28")))
    (is (false? (dates/recurrence-matches? "2026-01-31" "monthly" "2026-02-27")))

    ;; Yearly
    (is (true? (dates/recurrence-matches? "2026-12-01" "yearly" "2027-12-01")))
    (is (false? (dates/recurrence-matches? "2026-12-01" "yearly" "2027-12-02")))

    ;; Specific days of week (Mon, Tue, Thu)
    (is (= "days:mon,tue,thu" (dates/normalize-recurrence "days:thu, mon, tue, mon")))
    (is (= "Mon, Tue, Thu" (dates/format-recurrence-label "days:mon,tue,thu")))
    ;; 2026-12-01=Tue, 12-02=Wed, 12-03=Thu, 12-07=Mon
    (is (true? (dates/recurrence-matches? "2026-12-01" "days:mon,tue,thu" "2026-12-01")))
    (is (false? (dates/recurrence-matches? "2026-12-01" "days:mon,tue,thu" "2026-12-02")))
    (is (true? (dates/recurrence-matches? "2026-12-01" "days:mon,tue,thu" "2026-12-03")))
    (is (true? (dates/recurrence-matches? "2026-12-01" "days:mon,tue,thu" "2026-12-07"))))

  (testing "custom every:N rules (every N weeks on specific days, every N months on day or Nth weekday)"
    ;; Every 2 weeks on Sunday (Recycle: started 2021-09-19 Sun)
    (is (= "every:2w:sun" (dates/normalize-recurrence "every:2w:sun")))
    (is (= "Every 2 wks (Sun)" (dates/format-recurrence-label "every:2w:sun")))
    (is (true? (dates/recurrence-matches? "2021-09-19" "every:2w:sun" "2026-12-06")))
    (is (false? (dates/recurrence-matches? "2021-09-19" "every:2w:sun" "2026-12-13")))
    (is (true? (dates/recurrence-matches? "2021-09-19" "every:2w:sun" "2026-12-20")))
    (is (= "2026-12-20" (dates/next-matching-recurrence-date "2021-09-19" "every:2w:sun" "2026-12-08")))

    ;; Every 10 weeks on Sunday (Tenant Utilities: started 2022-03-06 Sun)
    (is (true? (dates/recurrence-matches? "2022-03-06" "every:10w:sun" "2026-12-20")))
    (is (= "2026-12-20" (dates/next-matching-recurrence-date "2022-03-06" "every:10w:sun" "2026-12-08")))

    ;; Every 2 weeks on multiple weekdays (Mon & Thu)
    (is (true? (dates/recurrence-matches? "2026-12-07" "every:2w:mon,thu" "2026-12-10")))
    (is (false? (dates/recurrence-matches? "2026-12-07" "every:2w:mon,thu" "2026-12-14")))
    (is (true? (dates/recurrence-matches? "2026-12-07" "every:2w:mon,thu" "2026-12-21")))
    (is (true? (dates/recurrence-matches? "2026-12-07" "every:2w:mon,thu" "2026-12-24")))

    ;; Every 2 months on 1st Saturday (Backups!: started 2023-08-05)
    (is (= "Every 2 mos (1st Sat)" (dates/format-recurrence-label "every:2m:1sat")))
    (is (true? (dates/recurrence-matches? "2023-08-05" "every:2m:1sat" "2026-12-05")))
    (is (false? (dates/recurrence-matches? "2023-08-05" "every:2m:1sat" "2027-01-02")))
    (is (true? (dates/recurrence-matches? "2023-08-05" "every:2m:1sat" "2027-02-06")))
    (is (= "2027-02-06" (dates/next-matching-recurrence-date "2023-08-05" "every:2m:1sat" "2026-12-08")))

    ;; Every 3 months on day 4 (Change air filter: started 2022-01-04)
    (is (= "Every 3 mos (day 4)" (dates/format-recurrence-label "every:3m:4")))
    (is (false? (dates/recurrence-matches? "2022-01-04" "every:3m:4" "2026-12-04")))
    (is (true? (dates/recurrence-matches? "2022-01-04" "every:3m:4" "2027-01-04")))
    (is (= "2027-01-04" (dates/next-matching-recurrence-date "2022-01-04" "every:3m:4" "2026-12-08")))

    ;; Monthly on last Friday (every:1m:-1fri)
    (is (= "Monthly (last Fri)" (dates/format-recurrence-label "every:1m:-1fri")))
    (is (true? (dates/recurrence-matches? "2026-11-27" "every:1m:-1fri" "2026-12-25")))
    (is (false? (dates/recurrence-matches? "2026-11-27" "every:1m:-1fri" "2026-12-18"))))

  (testing "recurrence end date (|until:YYYY-MM-DD) stops future occurrences while keeping past ones"
    (is (= "weekly|until:2026-12-14" (dates/with-recurrence-until "weekly" "2026-12-14")))
    (is (= "every:2w:sun|until:2026-12-20" (dates/normalize-recurrence "every:2w:sun|until:2026-12-20")))
    (is (= "Weekly · ends Dec 14" (dates/format-recurrence-label "weekly|until:2026-12-14")))
    (is (= "weekly" (dates/recurrence-select-value "weekly|until:2026-12-14")))
    (is (true? (dates/recurrence-matches? "2026-12-01" "daily|until:2026-12-03" "2026-12-01")))
    (is (true? (dates/recurrence-matches? "2026-12-01" "daily|until:2026-12-03" "2026-12-03")))
    (is (false? (dates/recurrence-matches? "2026-12-01" "daily|until:2026-12-03" "2026-12-04")))))
