// Runs only on the signed-in school's evaluation page. No JavaScript bridge.
(function (command, payload) {
    var course = document.querySelector('form select[name="pjkc"]');
    var save = document.querySelector('form input[name="Button1"]');
    var finish = document.querySelector('form input[name="Button2"]');
    var rows = Array.from(document.querySelectorAll('form #DataGrid1 select[name]'))
        .filter(function (el) { return /^DataGrid1[:$].*[:$]JS\d+$/i.test(el.name); });
    if (!course || !rows.length || !save || !/保存/.test(save.value.replace(/\s/g, '')))
        return { error: "当前页面没有可批量保存的评教表，请查看教务提示。" };
    var courses = Array.from(course.options).filter(function (option) {
        return option.value && !option.disabled;
    }).map(function (option) { return option.value; });
    var state = {
        current: course.value, courses: courses,
        fields: rows.map(function (row) {
            var tr = row.closest('tr');
            return row.name + '|' + (tr ? Array.from(tr.cells).filter(function (cell) {
                return !cell.querySelector('select,input');
            }).map(function (cell) { return cell.textContent.trim(); }).join('|') : '');
        }),
        values: rows.map(function (row) { return row.value; }),
        ready: finish && !finish.disabled && !/先完成/.test(finish.value)
    };
    if (command === 'read') return state;
    if (command === 'select') {
        if (course.disabled || courses.indexOf(payload.target) < 0 || !course.onchange)
            return { error: "课程列表发生变化，请重新核对。" };
        course.value = payload.target;
        course.dispatchEvent(new Event('change', { bubbles: true }));
        return { sent: true };
    }
    if (command !== 'save' || course.value !== payload.target ||
        JSON.stringify(state.fields) !== JSON.stringify(payload.fields))
        return { error: "评价指标发生变化，请在教务页面单独评价。" };
    if (save.disabled) return { wait: true };
    for (var i = 0; i < rows.length; i++) {
        var row = rows[i], rating = payload.values[i];
        if (!rating || row.disabled || (row.value && row.value !== rating) ||
            !Array.from(row.options).some(function (o) { return !o.disabled && o.value === rating; }))
            return { error: "存在已填内容或评分选项不同，请手动核对。" };
    }
    rows.forEach(function (row, i) {
        if (!row.value) {
            row.value = payload.values[i];
            row.dispatchEvent(new Event('change', { bubbles: true }));
        }
    });
    // Use the original button so that the school's own validation, countdown,
    // view state, text fields and postback behaviour are preserved.
    save.click();
    return { sent: true };
})
