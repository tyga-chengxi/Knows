import { ref, toRefs, reactive } from 'vue'
import {
  getApplication, addApplication, updateApplication, delApplication
} from '@/api/knows/application'
import { knowsMessage, knowsConfirm } from '@/knows-core/feedback'

/** 投递新增/修改/删除逻辑；表单与校验由 ApplicationFormDialog 承载。 */
export function useApplicationForm({ onSaved } = {}) {
  const { proxy } = getCurrentInstance()

  const open = ref(false)
  const title = ref('')
  const submitting = ref(false)

  const data = reactive({
    form: {},
    rules: {
      companyName: [{ required: true, message: '公司名称不能为空', trigger: 'blur' }],
      status: [{ required: true, message: '请选择进度状态', trigger: 'change' }]
    }
  })
  const { form, rules } = toRefs(data)

  function reset() {
    form.value = {
      applicationId: undefined,
      companyName: undefined,
      positionName: undefined,
      city: undefined,
      channel: '0',
      status: '0',
      applyDate: undefined,
      salaryRange: undefined,
      jobLink: undefined,
      jdText: undefined,
      resumeId: undefined,
      nextAction: undefined,
      nextDate: undefined,
      remark: undefined,
      eventNote: undefined
    }
    proxy.$refs.applicationRef?.clearValidate?.()
  }

  function handleAdd() {
    reset()
    form.value.applyDate = new Date().toISOString().slice(0, 10)
    open.value = true
    title.value = '新增投递记录'
  }

  function handleUpdate(row) {
    reset()
    getApplication(row.applicationId).then(response => {
      form.value = response.data || {}
      form.value.eventNote = undefined
      open.value = true
      title.value = '修改投递记录'
    }).catch(() => {})
  }

  function submitForm() {
    proxy.$refs.applicationRef.validate(valid => {
      if (!valid) return
      submitting.value = true
      const isUpdate = form.value.applicationId != undefined
      const request = isUpdate ? updateApplication(form.value) : addApplication(form.value)
      request.then(() => {
        knowsMessage.success(isUpdate ? '修改成功' : '新增成功')
        open.value = false
        onSaved?.()
      }).catch(() => {}).finally(() => {
        submitting.value = false
      })
    })
  }

  function cancel() {
    open.value = false
    reset()
  }

  function handleDelete(row) {
    knowsConfirm('是否确认删除「' + row.companyName + ' · ' + (row.positionName || '') + '」这条投递记录？')
      .then(() => delApplication(row.applicationId))
      .then(() => {
        onSaved?.()
        knowsMessage.success('删除成功')
      }).catch(() => {})
  }

  return { open, title, submitting, form, rules, reset, handleAdd, handleUpdate, submitForm, cancel, handleDelete }
}
