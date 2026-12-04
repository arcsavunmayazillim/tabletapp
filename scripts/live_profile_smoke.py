"""Explicit live API smoke test. Requires credentials in environment and --write.

Creates isolated QA consignments, checks package operations, deletes test packages,
then closes consignments. Closed QA consignments remain because the API has no delete.
"""
import argparse
import json
import os
import time
import urllib.error
import urllib.parse
import urllib.request

BASE = "https://api.takipsanplus.com/"
COMPANY_ID = 280
DEVICE_ID = 770
SPECS = [
    ("zara", 1, "read/consigmentZaraStore", "read/packageZaraTestStore", "read/packages"),
    ("lpp", 8, "read/consigmentZaraStore", "read/packageZaraTestStore", "read/packages"),
    ("kiabi", 174, "read/consigmentZaraStore", "read/packageZaraTestStore", "read/packages"),
    ("hm", 3, "read/consignmentHmStore", "read/packageHmStore", "read/packagesHm"),
    ("ms", 4, "read/consignmentMsUpcStore", "read/packageMsUpcStore", "read/packagesMsUpc"),
    ("dc", 11, "read/consignmentDcStore", "read/packageDcStore", "read/packagesDc"),
    ("target", 16, "read/consignmentTargetStore", "read/packageTargetStore", "read/packages"),
    ("levis", 13, "read/consignmentLevisStore", "read/packageLevisStore", "read/packages"),
    ("scotch", 136, "read/consignmentScotchsodaStore", "read/packageScotchsodaStore", "read/packages"),
    ("ms_alt", 143, "read/consignmentMsUpcStore", "read/packageMsUpcStore", "read/packagesMsUpc"),
]


def request(path, token=None, params=None, body=None):
    query = dict(params or {})
    if token:
        query["token"] = token
    url = BASE + path + "?" + urllib.parse.urlencode(query)
    data = json.dumps(body).encode() if body is not None else None
    req = urllib.request.Request(url, data=data, method="POST" if data else "GET")
    if data:
        req.add_header("Content-Type", "application/json")
    try:
        with urllib.request.urlopen(req, timeout=25) as response:
            return response.status, json.load(response)
    except urllib.error.HTTPError as error:
        raw = error.read().decode(errors="replace")
        try:
            return error.code, json.loads(raw)
        except json.JSONDecodeError:
            return error.code, {"status": "error", "errorMessage": raw[:250]}


def rows(path, token, params):
    code, root = request(path, token, params)
    if code >= 500:
        return code, [], root
    data = root.get("data")
    return code, data if isinstance(data, list) else [], root


def consignment_body(kind, consignee, name):
    data = {"consignee": str(consignee) if kind in ("ms", "ms_alt") else consignee,
            "delivery_date": "2026-11-05", "item_count": "1"}
    if kind in ("zara", "lpp", "kiabi"):
        data.update(consignee_id=consignee, po_number=name)
    elif kind in ("ms", "ms_alt"):
        data["po_number"] = name
    elif kind == "dc":
        data.update(country_code="", order_number=name)
    else:
        data.update(country_code="TRW191", db_list=[])
        if kind == "hm":
            data.update(po_no=name, sscc_code=f"QA{int(time.time())}")
            data["db_list"] = [{"count": "1", "gtin": "8690000000001", "gtinOld": "8690000000001",
                                "model": "QA", "name": name, "part": "QA", "referans": "QA",
                                "season": "QA", "size": "UND", "variant": "QA"}]
        elif kind == "levis":
            data.update(name=name, po_no=name, order_name=name)
            data["db_list"] = [{"dn": name, "eanCode": "8690000000001", "epc": "",
                                "legSize": "UND", "po": name, "printSize": "UND",
                                "productCode": "QA", "qty": "1", "size": "UND", "waistLine": "UND"}]
        else:
            data.update(po_no=name, order_name=name)
        if kind == "target":
            fields = ("assortment_item class color component_assort_qty component_class "
                      "component_department component_item component_item_desciprtion "
                      "component_item_total_qty component_style country_origin department "
                      "hs_tariff item item_barcode item_changed_date item_description "
                      "item_unit_cost item_unit_retail po_number shipping_documents size "
                      "ssp_quantity total_item_qty vcp_quantity vendor_id vendor_style").split()
            data["db_list"] = [{field: (name if field == "po_number" else "1") for field in fields}]
        elif kind == "scotch":
            fields = ("articleGroupDescription articleGroupNo articleName articleSize "
                      "articleStopped articleStyle colorId colorName ean "
                      "genderCollectionDescription searchName supplierCode yearSeason").split()
            data["db_list"] = [{field: (name if field == "articleName" else "1") for field in fields}]
    return {"dataList": data}


def package_body(kind, consignment, epc, ean):
    cid, oid = consignment["id"], consignment.get("order_id") or 0
    if kind == "dc":
        return {"dataList": {"consignmentId": cid, "device_id": DEVICE_ID, "package": 1,
                             "data": [{"ean": ean, "epcList": [{"epc": epc, "notExpected": 0, "size": "UND"}]}]}}
    ms = kind in ("ms", "ms_alt")
    data = {"box_type_id": 1, "consignmentId": str(cid) if ms else cid,
            "device_id": DEVICE_ID, "load_type": 1 if ms else "RFID", "model": "-",
            "orderId": str(oid) if ms else oid, "package": "1" if ms else 1,
            "size": "-", "data": [{"epc": epc, "notExpected": 0, "size": "UND"}]}
    if not ms:
        data.update(barcode=f"QA-SSCC-{cid}" if kind == "hm" else "", weight="0")
    if kind in ("zara", "lpp", "kiabi"):
        data.update(color="-", extraAlarmList=[])
    return {"dataList": data}


def package_rows(path, token, cid):
    code, data, root = rows(path, token, {"consignmentID": cid})
    if code >= 500 and path == "read/packagesHm":
        code, data, root = rows("read/packages", token, {"consignmentID": cid})
    return code, [row for row in data if row.get("id") or row.get("package_id")], root


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--write", action="store_true")
    parser.add_argument("--profiles", help="Comma-separated profile names; default all")
    args = parser.parse_args()
    if not args.write:
        parser.error("--write is required for live records")
    username, password = os.environ.get("ULOGS_USER"), os.environ.get("ULOGS_PASS")
    if not username or not password:
        parser.error("ULOGS_USER and ULOGS_PASS are required")
    code, login = request("read/login", params={"username": username, "password": password})
    assert code == 200 and login.get("status") == "success", "login failed"
    token = login["data"]["token"]
    _, consignees, _ = rows("read/consignees", token, {"companyID": COMPANY_ID})
    available = {row["id"] for row in consignees}
    _, eans, _ = rows("read/getEanFromCompany", token, {"companyID": COMPANY_ID})
    ean = next(row["ean_code"] for row in eans if row.get("ean_code"))
    _, initial, _ = rows("read/consignments", token, {"companyID": COMPANY_ID})
    existing_ids = {row["id"] for row in initial}
    results = []
    for index, (kind, consignee, cons_path, pkg_path, list_path) in enumerate(SPECS):
        if args.profiles and kind not in args.profiles.split(","):
            continue
        result = {"profile": kind, "consignee": consignee}
        if consignee not in available:
            result["result"] = "SKIP_NO_CONSIGNEE"
            results.append(result)
            continue
        name = f"codex-allprofiles-{int(time.time())}-{kind}"
        created = None
        try:
            status, root = request(cons_path, token, {"companyID": COMPANY_ID},
                                   consignment_body(kind, consignee, name))
            result["create_http"] = status
            result["create_status"] = root.get("status")
            result["create_message"] = root.get("errorMessage", "")[:180]
            _, current, _ = rows("read/consignments", token, {"companyID": COMPANY_ID})
            matches = [row for row in current if row["id"] not in existing_ids
                       and row.get("consignee_id") == consignee]
            matches.sort(key=lambda row: (not (row.get("name") or "").startswith(name), -row["id"]))
            if not matches:
                result["result"] = "CREATE_NOT_FOUND"
                continue
            created = matches[0]
            result["created_name"] = created.get("name")
            existing_ids.add(created["id"])
            cid = created["id"]
            result["consignment_id"] = cid
            status, before, _ = package_rows(list_path, token, cid)
            result["list_initial_http"] = status
            before_ids = {row.get("package_id") or row.get("id") for row in before}
            epc = "E28011912000" + f"{int(time.time()) + index:012X}"
            status, root = request(pkg_path, token, {"companyID": COMPANY_ID},
                                   package_body(kind, created, epc, ean))
            result["package_http"] = status
            result["package_status"] = root.get("status")
            result["package_message"] = root.get("errorMessage", "")[:180]
            status, after, _ = package_rows(list_path, token, cid)
            result["list_after_http"] = status
            new_ids = [row.get("package_id") or row.get("id") for row in after
                       if (row.get("package_id") or row.get("id")) not in before_ids]
            result["package_ids"] = new_ids
            result["result"] = "PACKAGE_VISIBLE" if new_ids else "PACKAGE_NOT_VISIBLE"
        except Exception as error:
            result["result"] = "EXCEPTION"
            result["exception"] = f"{type(error).__name__}: {error}"[:180]
        finally:
            if created:
                cid = created["id"]
                try:
                    _, packages, _ = package_rows(list_path, token, cid)
                    ids = [row.get("package_id") or row.get("id") for row in packages]
                    ids = [value for value in ids if value]
                    if ids:
                        body = {"dataList": {"consignmentId": cid,
                                             "data": [{"id": str(value)} for value in ids]}}
                        if kind == "dc":
                            body["dataList"]["readType"] = "db"
                        delete_path = "read/deletePackagesDc" if kind == "dc" else "read/deletePackages"
                        status, root = request(delete_path, token, {"companyID": COMPANY_ID}, body)
                        result["delete_http"] = status
                        result["delete_status"] = root.get("status")
                    _, remaining, _ = package_rows(list_path, token, cid)
                    result["remaining_packages"] = len(remaining)
                    status, root = request("read/closeConsignment", token,
                                           {"companyID": COMPANY_ID, "consignmentId": cid})
                    result["close_http"] = status
                    result["close_status"] = root.get("status")
                except Exception as error:
                    result["cleanup_exception"] = f"{type(error).__name__}: {error}"[:180]
            results.append(result)
            print(json.dumps(result, ensure_ascii=False), flush=True)
    print("SUMMARY", json.dumps(results, ensure_ascii=False))


if __name__ == "__main__":
    main()
